package state_test

import (
	"path/filepath"
	"testing"

	"github.com/anki-sync/kobo-nickel/internal/state"
)

func TestLoadMissingReturnsEmpty(t *testing.T) {
	path := filepath.Join(t.TempDir(), "nested", "state.json")

	st, err := state.Load(path)
	if err != nil {
		t.Fatalf("Load missing file returned error: %v", err)
	}
	if st.LastSyncTimestamp != "" || len(st.Books) != 0 {
		t.Fatalf("expected empty state, got %+v", st)
	}
}

func TestSaveAndLoadRoundTrip(t *testing.T) {
	path := filepath.Join(t.TempDir(), "anki-sync", "state.json")
	want := state.SyncState{
		LastSyncTimestamp: "2026-12-03T14:20:00.000",
		Books:             map[string]string{"vol-2": "2026-12-03T15:00:00.000"},
	}

	if err := state.Save(path, want); err != nil {
		t.Fatalf("Save failed: %v", err)
	}

	got, err := state.Load(path)
	if err != nil {
		t.Fatalf("Load failed: %v", err)
	}
	if got.LastSyncTimestamp != want.LastSyncTimestamp || got.Books["vol-2"] != want.Books["vol-2"] {
		t.Fatalf("got %+v, want %+v", got, want)
	}
}

func TestPerBookAndGlobalCursorInteraction(t *testing.T) {
	var st state.SyncState

	// Sync only Book B at 11:00; Book A's cursor must remain empty.
	st.MarkBookSynced("book-b", "2026-12-03T11:00:00.000")
	if got := st.CursorForBook("book-b"); got != "2026-12-03T11:00:00.000" {
		t.Fatalf("expected book-b cursor 11:00, got %q", got)
	}
	if got := st.CursorForBook("book-a"); got != "" {
		t.Fatalf("expected book-a cursor empty, got %q", got)
	}

	// All-books sync catches up Book A at 10:00; Book B's newer 11:00 cursor must stay intact.
	st.MarkAllSynced("2026-12-03T10:00:00.000")
	if st.LastSyncTimestamp != "2026-12-03T10:00:00.000" {
		t.Fatalf("unexpected global watermark: %q", st.LastSyncTimestamp)
	}
	if got := st.CursorForBook("book-b"); got != "2026-12-03T11:00:00.000" {
		t.Fatalf("book-b cursor was lost: got %q", got)
	}
	if got := st.CursorForBook("book-a"); got != "2026-12-03T10:00:00.000" {
		t.Fatalf("book-a should inherit global cursor 10:00, got %q", got)
	}

	// All-books sync reaches 12:00; Book B's older per-book entry should be pruned.
	st.MarkAllSynced("2026-12-03T12:00:00.000")
	if len(st.Books) != 0 {
		t.Fatalf("expected redundant per-book cursors to be pruned, got %+v", st.Books)
	}
	if got := st.CursorForBook("book-b"); got != "2026-12-03T12:00:00.000" {
		t.Fatalf("expected book-b cursor 12:00, got %q", got)
	}
}

func TestResetBookAndResetAll(t *testing.T) {
	st := state.SyncState{LastSyncTimestamp: "2026-12-03T14:00:00.000"}

	// Resetting a single book sets its cursor to "" without resetting other books.
	st.ResetBook("book-b")
	if got := st.CursorForBook("book-b"); got != "" {
		t.Fatalf("expected reset book-b cursor to be empty, got %q", got)
	}
	if got := st.CursorForBook("book-a"); got != "2026-12-03T14:00:00.000" {
		t.Fatalf("expected book-a cursor to stay 14:00, got %q", got)
	}
	if got := st.MinCursor(); got != "" {
		t.Fatalf("expected MinCursor to be empty when a book is reset, got %q", got)
	}

	// Re-syncing book-b through its older highlights clears its reset override.
	st.MarkBookSynced("book-b", "2026-12-03T13:50:00.000")
	if len(st.Books) != 0 {
		t.Fatalf("expected book-b reset override to clear after re-sync, got %+v", st.Books)
	}
	if got := st.CursorForBook("book-b"); got != "2026-12-03T14:00:00.000" {
		t.Fatalf("expected book-b to return to global watermark 14:00, got %q", got)
	}

	// ResetAll clears everything.
	st.MarkBookSynced("book-c", "2026-12-03T15:00:00.000")
	st.ResetAll()
	if st.LastSyncTimestamp != "" || len(st.Books) != 0 {
		t.Fatalf("expected empty state after ResetAll, got %+v", st)
	}
}
