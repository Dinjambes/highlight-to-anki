// Package protocol defines the shared network contract between Kobo clients
// (NickelMenu Go sender, KOReader plugin) and the receiver (Android companion
// app).
package protocol

const (
	// DeviceKobo identifies highlights sent from a Kobo e-reader.
	DeviceKobo = "kobo"

	// DiscoveryMessage is the UDP broadcast payload sent by Kobo clients to
	// locate the companion server on the local network.
	DiscoveryMessage = "KOBOSYNC_DISCOVER"

	// DefaultDiscoveryPort is the UDP port used for local network discovery.
	DefaultDiscoveryPort = 45678

	// DefaultHTTPPort is the default TCP port for the companion HTTP server.
	DefaultHTTPPort = 8080

	// HighlightsEndpoint is the HTTP path that receives highlight batches.
	HighlightsEndpoint = "/highlights"
)

// Highlight represents a single highlighted passage exported from a Kobo.
type Highlight struct {
	Text       string `json:"text"`
	Annotation string `json:"annotation"`
	Context    string `json:"context,omitempty"`
	BookTitle  string `json:"book_title"`
	CreatedAt  string `json:"created_at"`
}

// HighlightsPayload is the JSON request body sent to POST /highlights.
type HighlightsPayload struct {
	Device     string      `json:"device"`
	Highlights []Highlight `json:"highlights"`
}
