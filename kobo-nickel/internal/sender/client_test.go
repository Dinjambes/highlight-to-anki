package sender_test

import (
	"context"
	"encoding/json"
	"net/http"
	"net/http/httptest"
	"testing"
	"time"

	"github.com/anki-sync/kobo-nickel/internal/protocol"
	"github.com/anki-sync/kobo-nickel/internal/sender"
)

func TestSendHighlightsSuccess(t *testing.T) {
	var received protocol.HighlightsPayload
	srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if r.Method != http.MethodPost || r.URL.Path != protocol.HighlightsEndpoint {
			t.Errorf("unexpected request: %s %s", r.Method, r.URL.Path)
			w.WriteHeader(http.StatusNotFound)
			return
		}
		if err := json.NewDecoder(r.Body).Decode(&received); err != nil {
			t.Errorf("decode payload: %v", err)
			w.WriteHeader(http.StatusBadRequest)
			return
		}
		w.WriteHeader(http.StatusOK)
	}))
	defer srv.Close()

	payload := protocol.HighlightsPayload{
		Device: protocol.DeviceKobo,
		Highlights: []protocol.Highlight{
			{
				Text:      "madrugar",
				BookTitle: "El Alquimista",
				CreatedAt: "2026-12-03T14:20:00Z",
			},
		},
	}

	client := sender.NewClient(2 * time.Second)
	if err := client.SendHighlights(context.Background(), srv.URL, payload); err != nil {
		t.Fatalf("SendHighlights returned error: %v", err)
	}

	if received.Device != protocol.DeviceKobo || len(received.Highlights) != 1 || received.Highlights[0].Text != "madrugar" {
		t.Fatalf("unexpected received payload: %+v", received)
	}
}

func TestSendHighlightsNon200Fails(t *testing.T) {
	srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		http.Error(w, "busy", http.StatusServiceUnavailable)
	}))
	defer srv.Close()

	client := sender.NewClient(2 * time.Second)
	err := client.SendHighlights(context.Background(), srv.URL, protocol.HighlightsPayload{
		Device: protocol.DeviceKobo,
	})
	if err == nil {
		t.Fatal("expected error for 503 response, got nil")
	}
}
