// Command kobo-sync reads newly created highlights from KoboReader.sqlite,
// discovers the companion receiver over the local network via UDP broadcast,
// and POSTs the batch to /highlights.
package main

import (
	"context"
	"encoding/json"
	"flag"
	"fmt"
	"io"
	"os"
	"time"

	"github.com/anki-sync/kobo-nickel/internal/discovery"
	"github.com/anki-sync/kobo-nickel/internal/kobo"
	"github.com/anki-sync/kobo-nickel/internal/protocol"
	"github.com/anki-sync/kobo-nickel/internal/sender"
	"github.com/anki-sync/kobo-nickel/internal/state"
)

// version is overridden at build time via -ldflags="-X main.version=X.Y.Z".
var version = "dev"

const (
	defaultDBPath       = "/mnt/onboard/.kobo/KoboReader.sqlite"
	defaultStatePath    = "/mnt/onboard/.adds/anki-sync/state.json"
	defaultOnboardRoot  = "/mnt/onboard"
	defaultContextWords = 5
	defaultTimeout      = 7 * time.Second
)

type config struct {
	dbPath        string
	statePath     string
	onboardRoot   string
	contextWords  int
	serverURL     string
	discoveryPort int
	timeout       time.Duration
	currentBook   bool
	reset         bool
	dryRun        bool
	verbose       bool
	showVersion   bool
}

func main() {
	cfg := parseFlags()
	if cfg.showVersion {
		fmt.Fprintf(os.Stdout, "kobo-sync %s\n", version)
		return
	}

	ctx, cancel := context.WithTimeout(context.Background(), cfg.timeout)
	defer cancel()

	if err := run(ctx, cfg, os.Stdout, os.Stderr); err != nil {
		// Write concise error to stdout as well so NickelMenu's cmd_output popup
		// always displays a clear message on the Kobo screen.
		fmt.Fprintf(os.Stdout, "Sync failed: %v\n", err)
		os.Exit(1)
	}
}

func parseFlags() config {
	var cfg config
	flag.StringVar(&cfg.dbPath, "db", defaultDBPath, "Path to KoboReader.sqlite")
	flag.StringVar(&cfg.statePath, "state", defaultStatePath, "Path to local sync state JSON file")
	flag.StringVar(&cfg.onboardRoot, "onboard-root", defaultOnboardRoot, "Root path mapping file:///mnt/onboard/ book URIs for EPUB context extraction")
	flag.IntVar(&cfg.contextWords, "context-words", defaultContextWords, "Number of words before and after each highlight to extract (-1 disables)")
	flag.StringVar(&cfg.serverURL, "server", "", "Companion server base URL (skips UDP discovery when set, e.g. http://192.168.1.42:8080)")
	flag.IntVar(&cfg.discoveryPort, "discovery-port", protocol.DefaultDiscoveryPort, "UDP port for companion server discovery")
	flag.DurationVar(&cfg.timeout, "timeout", defaultTimeout, "Overall sync timeout")
	flag.BoolVar(&cfg.currentBook, "current-book", false, "Scope sync or reset to the most recently opened book")
	flag.BoolVar(&cfg.reset, "reset", false, "Reset saved sync date in state.json without syncing (global, or current book with -current-book)")
	flag.BoolVar(&cfg.dryRun, "dry-run", false, "Read and print new highlights without sending or updating state.json")
	flag.BoolVar(&cfg.verbose, "verbose", false, "Print detailed diagnostic logs to stderr")
	flag.BoolVar(&cfg.showVersion, "version", false, "Print kobo-sync version and exit")
	flag.Parse()
	return cfg
}

func run(ctx context.Context, cfg config, stdout, stderr io.Writer) error {
	logf := func(format string, args ...any) {
		if cfg.verbose {
			fmt.Fprintf(stderr, "[kobo-sync] "+format+"\n", args...)
		}
	}

	logf("kobo-sync %s", version)

	// 1. Load last sync checkpoint.
	syncState, err := state.Load(cfg.statePath)
	if err != nil {
		return err
	}
	logf("loaded state from %s (last_sync_timestamp=%q, tracked_books=%d)",
		cfg.statePath, syncState.LastSyncTimestamp, len(syncState.Books))

	// 2. Resolve currently open book when -current-book is requested.
	var targetBook *kobo.Book
	if cfg.currentBook {
		book, err := kobo.CurrentBook(ctx, cfg.dbPath)
		if err != nil {
			return err
		}
		targetBook = &book
		logf("scoped to current book %q (volume=%q, cursor=%q)",
			book.Title, book.VolumeID, syncState.CursorForBook(book.VolumeID))
	}

	// 3. Handle -reset mode (no network calls).
	if cfg.reset {
		if targetBook != nil {
			syncState.ResetBook(targetBook.VolumeID)
			if err := state.Save(cfg.statePath, syncState); err != nil {
				return fmt.Errorf("reset book sync state: %w", err)
			}
			logf("reset sync state for %q in %s", targetBook.VolumeID, cfg.statePath)
			fmt.Fprintf(stdout, "Reset sync state for %q.\n", targetBook.Title)
			return nil
		}

		syncState.ResetAll()
		if err := state.Save(cfg.statePath, syncState); err != nil {
			return fmt.Errorf("reset all sync state: %w", err)
		}
		logf("reset all sync state in %s", cfg.statePath)
		fmt.Fprintln(stdout, "Reset sync state for all books.")
		return nil
	}

	// 4. Read new highlights from KoboReader.sqlite in read-only mode.
	readOpts := kobo.ReadOptions{
		GlobalSince:   syncState.MinCursor(),
		CursorForBook: syncState.CursorForBook,
		OnboardRoot:   cfg.onboardRoot,
		ContextWords:  cfg.contextWords,
	}
	if targetBook != nil {
		readOpts.VolumeID = targetBook.VolumeID
	}

	readResult, err := kobo.ReadHighlights(ctx, cfg.dbPath, readOpts)
	if err != nil {
		return err
	}

	if len(readResult.Highlights) == 0 {
		if targetBook != nil {
			fmt.Fprintf(stdout, "No new highlights in %q.\n", targetBook.Title)
		} else {
			fmt.Fprintln(stdout, "No new highlights to sync.")
		}
		return nil
	}
	logf("found %d new highlight(s) (latest=%q)", len(readResult.Highlights), readResult.LatestTimestamp)

	payload := protocol.HighlightsPayload{
		Device:     protocol.DeviceKobo,
		Highlights: readResult.Highlights,
	}

	if cfg.dryRun {
		data, err := json.MarshalIndent(payload, "", "  ")
		if err != nil {
			return fmt.Errorf("encode dry-run output: %w", err)
		}
		fmt.Fprintln(stdout, string(data))
		return nil
	}

	// 5. Locate the companion receiver via UDP broadcast unless overridden.
	serverURL := cfg.serverURL
	if serverURL == "" {
		serverURL, err = discovery.Discover(ctx, discovery.Options{
			Port: cfg.discoveryPort,
			Logf: logf,
		})
		if err != nil {
			return fmt.Errorf("could not find receiver on local network (%w)", err)
		}
		logf("discovered companion server at %s", serverURL)
	} else {
		logf("using configured companion server %s", serverURL)
	}

	// 6. POST highlights to the receiver.
	client := sender.NewClient(cfg.timeout)
	if err := client.SendHighlights(ctx, serverURL, payload); err != nil {
		return err
	}
	logf("receiver acknowledged batch with 200 OK")

	// 7. Persist updated checkpoint only after a confirmed 200 OK.
	if targetBook != nil {
		syncState.MarkBookSynced(targetBook.VolumeID, readResult.LatestTimestamp)
	} else {
		syncState.MarkAllSynced(readResult.LatestTimestamp)
	}
	if err := state.Save(cfg.statePath, syncState); err != nil {
		return fmt.Errorf("highlights sent, but failed to save state: %w", err)
	}
	logf("saved state checkpoint to %s", cfg.statePath)

	if targetBook != nil {
		fmt.Fprintf(stdout, "Synced %d highlight(s) from %q to %s\n", len(readResult.Highlights), targetBook.Title, serverURL)
	} else {
		fmt.Fprintf(stdout, "Synced %d highlight(s) to %s\n", len(readResult.Highlights), serverURL)
	}
	return nil
}
