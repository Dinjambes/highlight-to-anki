package discovery_test

import (
	"context"
	"testing"
	"time"

	"github.com/anki-sync/kobo-nickel/internal/discovery"
)

func TestDiscoveryRoundTrip(t *testing.T) {
	ctx, cancel := context.WithTimeout(context.Background(), 5*time.Second)
	defer cancel()

	responder, err := discovery.StartResponder(ctx, discovery.ResponderConfig{
		ListenAddr:    "127.0.0.1:0",
		HTTPPort:      8085,
		AdvertiseHost: "127.0.0.1",
	})
	if err != nil {
		t.Fatalf("StartResponder: %v", err)
	}
	defer responder.Close()

	gotURL, err := discovery.Discover(ctx, discovery.Options{
		Port:           responder.Addr().Port,
		Attempts:       2,
		AttemptTimeout: 500 * time.Millisecond,
		Targets:        []string{responder.Addr().String()},
	})
	if err != nil {
		t.Fatalf("Discover: %v", err)
	}

	wantURL := "http://127.0.0.1:8085"
	if gotURL != wantURL {
		t.Fatalf("got %q, want %q", gotURL, wantURL)
	}
}
