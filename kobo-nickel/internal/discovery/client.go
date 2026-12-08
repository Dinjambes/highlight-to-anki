// Package discovery implements local-network UDP broadcast discovery so Kobo
// clients can locate the companion server despite DHCP IP address changes.
package discovery

import (
	"context"
	"errors"
	"fmt"
	"net"
	"net/url"
	"strings"
	"time"

	"github.com/anki-sync/kobo-nickel/internal/protocol"
)

const (
	defaultAttempts       = 3
	defaultAttemptTimeout = 1500 * time.Millisecond
)

// Options configures UDP discovery behavior. Zero values use sensible defaults.
type Options struct {
	Port           int
	Attempts       int
	AttemptTimeout time.Duration
	// Targets overrides the computed broadcast targets when non-empty.
	// Primarily useful for deterministic tests.
	Targets []string
	// Logf receives optional verbose diagnostic messages.
	Logf func(format string, args ...any)
}

// Discover broadcasts KOBOSYNC_DISCOVER over the local network and returns the
// first valid HTTP(S) base URL returned by a companion receiver.
func Discover(ctx context.Context, opts Options) (string, error) {
	if opts.Port <= 0 {
		opts.Port = protocol.DefaultDiscoveryPort
	}
	if opts.Attempts <= 0 {
		opts.Attempts = defaultAttempts
	}
	if opts.AttemptTimeout <= 0 {
		opts.AttemptTimeout = defaultAttemptTimeout
	}

	targets, err := resolveTargets(opts.Targets, opts.Port)
	if err != nil {
		return "", fmt.Errorf("resolve broadcast targets: %w", err)
	}

	conn, err := net.ListenUDP("udp4", &net.UDPAddr{IP: net.IPv4zero, Port: 0})
	if err != nil {
		return "", fmt.Errorf("open UDP socket: %w", err)
	}
	defer conn.Close()

	// Unblock ReadFromUDP promptly if the parent context is cancelled.
	stopCancel := context.AfterFunc(ctx, func() {
		_ = conn.SetReadDeadline(time.Now())
	})
	defer stopCancel()

	payload := []byte(protocol.DiscoveryMessage)
	buf := make([]byte, 1024)

	for attempt := 1; attempt <= opts.Attempts; attempt++ {
		if ctx.Err() != nil {
			return "", ctx.Err()
		}

		sent := 0
		for _, target := range targets {
			if _, writeErr := conn.WriteToUDP(payload, target); writeErr != nil {
				logf(opts.Logf, "discovery attempt %d: send to %s failed: %v", attempt, target, writeErr)
				continue
			}
			sent++
			logf(opts.Logf, "discovery attempt %d: broadcast %q -> %s", attempt, protocol.DiscoveryMessage, target)
		}
		if sent == 0 {
			return "", fmt.Errorf("failed to send UDP broadcast to any target on port %d", opts.Port)
		}

		deadline := time.Now().Add(opts.AttemptTimeout)
		if ctxDeadline, ok := ctx.Deadline(); ok && ctxDeadline.Before(deadline) {
			deadline = ctxDeadline
		}
		if err := conn.SetReadDeadline(deadline); err != nil {
			return "", fmt.Errorf("set UDP read deadline: %w", err)
		}

		for {
			n, remoteAddr, readErr := conn.ReadFromUDP(buf)
			if readErr != nil {
				if ctx.Err() != nil {
					return "", ctx.Err()
				}
				var netErr net.Error
				if errors.As(readErr, &netErr) && netErr.Timeout() {
					break
				}
				return "", fmt.Errorf("read UDP discovery reply: %w", readErr)
			}

			reply := strings.TrimSpace(string(buf[:n]))
			logf(opts.Logf, "discovery reply from %s: %q", remoteAddr, reply)

			if baseURL, valid := validateServerURL(reply); valid {
				return baseURL, nil
			}
		}
	}

	return "", fmt.Errorf("no companion receiver responded on UDP port %d after %d attempts", opts.Port, opts.Attempts)
}

func resolveTargets(overrides []string, port int) ([]*net.UDPAddr, error) {
	if len(overrides) > 0 {
		addrs := make([]*net.UDPAddr, 0, len(overrides))
		for _, raw := range overrides {
			addr, err := net.ResolveUDPAddr("udp4", raw)
			if err != nil {
				return nil, fmt.Errorf("parse target %q: %w", raw, err)
			}
			addrs = append(addrs, addr)
		}
		return addrs, nil
	}

	seen := make(map[string]struct{})
	var addrs []*net.UDPAddr
	add := func(ip net.IP) {
		key := ip.String()
		if _, exists := seen[key]; exists {
			return
		}
		seen[key] = struct{}{}
		addrs = append(addrs, &net.UDPAddr{IP: ip, Port: port})
	}

	// Send to each active IPv4 subnet's directed broadcast address first, as
	// some Wi-Fi routers and mobile hotspots handle directed broadcasts more
	// reliably than 255.255.255.255.
	for _, bcast := range subnetBroadcastIPs() {
		add(bcast)
	}
	add(net.IPv4bcast)

	return addrs, nil
}

func subnetBroadcastIPs() []net.IP {
	ifaces, err := net.Interfaces()
	if err != nil {
		return nil
	}

	var result []net.IP
	for _, iface := range ifaces {
		if iface.Flags&net.FlagUp == 0 || iface.Flags&net.FlagBroadcast == 0 || iface.Flags&net.FlagLoopback != 0 {
			continue
		}
		addrs, err := iface.Addrs()
		if err != nil {
			continue
		}
		for _, a := range addrs {
			ipNet, ok := a.(*net.IPNet)
			if !ok {
				continue
			}
			ip4 := ipNet.IP.To4()
			if ip4 == nil || len(ipNet.Mask) != net.IPv4len {
				continue
			}
			bcast := make(net.IP, net.IPv4len)
			for i := 0; i < net.IPv4len; i++ {
				bcast[i] = ip4[i] | ^ipNet.Mask[i]
			}
			result = append(result, bcast)
		}
	}
	return result
}

func validateServerURL(raw string) (string, bool) {
	u, err := url.Parse(raw)
	if err != nil {
		return "", false
	}
	if (u.Scheme != "http" && u.Scheme != "https") || u.Host == "" {
		return "", false
	}
	return strings.TrimRight(u.String(), "/"), true
}

func logf(fn func(string, ...any), format string, args ...any) {
	if fn != nil {
		fn(format, args...)
	}
}
