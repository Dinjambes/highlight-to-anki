// Package sender posts highlight batches to the companion HTTP receiver.
package sender

import (
	"bytes"
	"context"
	"encoding/json"
	"fmt"
	"io"
	"net/http"
	"strings"
	"time"

	"github.com/anki-sync/kobo-nickel/internal/protocol"
)

const (
	defaultHTTPTimeout   = 5 * time.Second
	maxErrorBodyReadSize = 512
)

// Client sends highlight payloads over HTTP.
type Client struct {
	HTTPClient *http.Client
}

// NewClient creates a Client with a sensible default timeout.
func NewClient(timeout time.Duration) *Client {
	if timeout <= 0 {
		timeout = defaultHTTPTimeout
	}
	return &Client{
		HTTPClient: &http.Client{Timeout: timeout},
	}
}

// SendHighlights POSTs payload to <serverURL>/highlights and returns nil only
// when the server responds with HTTP 200 OK.
func (c *Client) SendHighlights(ctx context.Context, serverURL string, payload protocol.HighlightsPayload) error {
	body, err := json.Marshal(payload)
	if err != nil {
		return fmt.Errorf("encode highlights payload: %w", err)
	}

	endpoint := strings.TrimRight(serverURL, "/") + protocol.HighlightsEndpoint
	req, err := http.NewRequestWithContext(ctx, http.MethodPost, endpoint, bytes.NewReader(body))
	if err != nil {
		return fmt.Errorf("create POST request for %s: %w", endpoint, err)
	}
	req.Header.Set("Content-Type", "application/json")

	httpClient := c.HTTPClient
	if httpClient == nil {
		httpClient = &http.Client{Timeout: defaultHTTPTimeout}
	}

	resp, err := httpClient.Do(req)
	if err != nil {
		return fmt.Errorf("POST %s: %w", endpoint, err)
	}
	defer resp.Body.Close()

	if resp.StatusCode != http.StatusOK {
		snippet, _ := io.ReadAll(io.LimitReader(resp.Body, maxErrorBodyReadSize))
		msg := strings.TrimSpace(string(snippet))
		if msg != "" {
			return fmt.Errorf("receiver returned %s: %s", resp.Status, msg)
		}
		return fmt.Errorf("receiver returned %s", resp.Status)
	}

	// Drain body so the underlying connection can be cleanly closed/reused.
	_, _ = io.Copy(io.Discard, io.LimitReader(resp.Body, 4096))
	return nil
}
