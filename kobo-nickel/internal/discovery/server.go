package discovery

import (
	"context"
	"errors"
	"fmt"
	"net"
	"strings"

	"github.com/anki-sync/kobo-nickel/internal/protocol"
)

// ResponderConfig configures the UDP discovery responder.
type ResponderConfig struct {
	// ListenAddr is the UDP bind address (defaults to ":45678").
	ListenAddr string
	// HTTPPort is the TCP port advertised in the discovery reply URL.
	HTTPPort int
	// AdvertiseHost optionally overrides automatic local IP detection.
	AdvertiseHost string
	// OnDiscover is invoked whenever a valid discovery packet is answered.
	OnDiscover func(remote *net.UDPAddr, replyURL string)
	// OnError is invoked on non-fatal packet read/write errors.
	OnError func(err error)
}

// Responder listens for UDP KOBOSYNC_DISCOVER packets and replies with this
// host's HTTP base URL.
type Responder struct {
	conn *net.UDPConn
	cfg  ResponderConfig
}

// StartResponder binds the UDP socket and begins answering discovery requests
// in the background until ctx is cancelled or Close is called.
func StartResponder(ctx context.Context, cfg ResponderConfig) (*Responder, error) {
	if cfg.ListenAddr == "" {
		cfg.ListenAddr = fmt.Sprintf(":%d", protocol.DefaultDiscoveryPort)
	}
	if cfg.HTTPPort <= 0 {
		cfg.HTTPPort = protocol.DefaultHTTPPort
	}

	udpAddr, err := net.ResolveUDPAddr("udp4", cfg.ListenAddr)
	if err != nil {
		return nil, fmt.Errorf("resolve UDP listen address %q: %w", cfg.ListenAddr, err)
	}

	conn, err := net.ListenUDP("udp4", udpAddr)
	if err != nil {
		return nil, fmt.Errorf("listen UDP %q: %w", cfg.ListenAddr, err)
	}

	r := &Responder{conn: conn, cfg: cfg}
	go r.serve(ctx)
	return r, nil
}

// Addr returns the bound local UDP address (useful when binding to port 0 in tests).
func (r *Responder) Addr() *net.UDPAddr {
	return r.conn.LocalAddr().(*net.UDPAddr)
}

// Close shuts down the UDP listener.
func (r *Responder) Close() error {
	return r.conn.Close()
}

func (r *Responder) serve(ctx context.Context) {
	stopCancel := context.AfterFunc(ctx, func() {
		_ = r.conn.Close()
	})
	defer stopCancel()

	buf := make([]byte, 1024)
	for {
		n, remoteAddr, err := r.conn.ReadFromUDP(buf)
		if err != nil {
			if ctx.Err() != nil || errors.Is(err, net.ErrClosed) {
				return
			}
			if r.cfg.OnError != nil {
				r.cfg.OnError(fmt.Errorf("read UDP packet: %w", err))
			}
			continue
		}

		msg := strings.TrimSpace(string(buf[:n]))
		if msg != protocol.DiscoveryMessage {
			continue
		}

		host := r.cfg.AdvertiseHost
		if host == "" {
			host = resolveReplyHost(remoteAddr.IP)
		}
		replyURL := fmt.Sprintf("http://%s:%d", host, r.cfg.HTTPPort)

		if _, err := r.conn.WriteToUDP([]byte(replyURL), remoteAddr); err != nil {
			if r.cfg.OnError != nil {
				r.cfg.OnError(fmt.Errorf("reply to %s: %w", remoteAddr, err))
			}
			continue
		}

		if r.cfg.OnDiscover != nil {
			r.cfg.OnDiscover(remoteAddr, replyURL)
		}
	}
}

// resolveReplyHost picks the local IPv4 address best suited to reach requesterIP.
// Checking interface subnets first avoids advertising Docker/WSL/VPN adapters
// on multi-homed PCs.
func resolveReplyHost(requesterIP net.IP) string {
	if requesterIP != nil && requesterIP.IsLoopback() {
		return "127.0.0.1"
	}

	if requesterIP != nil {
		if ip := matchingInterfaceIP(requesterIP); ip != "" {
			return ip
		}
		if ip := routeLocalIP(requesterIP.String()); ip != "" {
			return ip
		}
	}

	if ips := LocalIPv4Addresses(); len(ips) > 0 {
		return ips[0]
	}
	return "127.0.0.1"
}

func matchingInterfaceIP(peer net.IP) string {
	ifaces, err := net.Interfaces()
	if err != nil {
		return ""
	}
	for _, iface := range ifaces {
		if iface.Flags&net.FlagUp == 0 || iface.Flags&net.FlagLoopback != 0 {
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
			if ip4 != nil && ipNet.Contains(peer) {
				return ip4.String()
			}
		}
	}
	return ""
}

func routeLocalIP(peerIP string) string {
	conn, err := net.Dial("udp4", net.JoinHostPort(peerIP, "80"))
	if err != nil {
		return ""
	}
	defer conn.Close()

	localAddr, ok := conn.LocalAddr().(*net.UDPAddr)
	if !ok || localAddr.IP == nil {
		return ""
	}
	return localAddr.IP.String()
}

// LocalIPv4Addresses returns all non-loopback IPv4 addresses on active network
// interfaces, useful for startup diagnostics.
func LocalIPv4Addresses() []string {
	ifaces, err := net.Interfaces()
	if err != nil {
		return nil
	}

	var ips []string
	for _, iface := range ifaces {
		if iface.Flags&net.FlagUp == 0 || iface.Flags&net.FlagLoopback != 0 {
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
			if ip4 := ipNet.IP.To4(); ip4 != nil {
				ips = append(ips, ip4.String())
			}
		}
	}
	return ips
}
