package kobo_test

import (
	"context"
	"database/sql"
	"path/filepath"
	"testing"

	_ "modernc.org/sqlite"

	"github.com/anki-sync/kobo-nickel/internal/kobo"
	"github.com/anki-sync/kobo-nickel/internal/state"
)

func createTestKoboDB(t *testing.T) string {
	t.Helper()

	dbPath := filepath.Join(t.TempDir(), "KoboReader.sqlite")
	db, err := sql.Open("sqlite", dbPath)
	if err != nil {
		t.Fatalf("open test db: %v", err)
	}
	defer db.Close()

	schema := `
	CREATE TABLE content (
		ContentID    TEXT PRIMARY KEY,
		ContentType  TEXT,
		Title        TEXT,
		DateLastRead TEXT
	);
	CREATE TABLE Bookmark (
		BookmarkID   TEXT PRIMARY KEY,
		VolumeID     TEXT,
		Text         TEXT,
		Annotation   TEXT,
		DateCreated  TEXT,
		DateModified TEXT
	);
	INSERT INTO content (ContentID, ContentType, Title, DateLastRead) VALUES
		('vol-1', '6', 'El Alquimista',        '2026-12-03T14:10:00Z'),
		('vol-2', '6', 'Cien años de soledad', '2026-12-03T14:35:00Z'),
		('chap-1', '9', 'Chapter 1',           '2026-12-03T15:00:00Z');

	INSERT INTO Bookmark (BookmarkID, VolumeID, Text, Annotation, DateCreated, DateModified) VALUES
		('b1', 'vol-1', '  madrugar  ', NULL, '2026-12-03T14:20:00.000', '2026-12-03T14:20:00.000'),
		('b2', 'vol-1', 'aprovechar', 'to take advantage of', '2026-12-03T14:25:00Z', '2026-12-03T14:25:00Z'),
		('b3', 'vol-2', NULL, 'dog-ear bookmark', '2026-12-03T14:26:00.000', '2026-12-03T14:26:00.000'),
		('b4', 'vol-2', '   ', '', '2026-12-03T14:27:00.000', '2026-12-03T14:27:00.000'),
		('b5', 'vol-2', 'estirpe', '', '2026-12-03T14:30:00.000', '2026-12-03T14:30:00.000');
	`
	if _, err := db.Exec(schema); err != nil {
		t.Fatalf("seed test db: %v", err)
	}
	return dbPath
}

func TestCurrentBookPicksMostRecentContentType6(t *testing.T) {
	dbPath := createTestKoboDB(t)

	book, err := kobo.CurrentBook(context.Background(), dbPath)
	if err != nil {
		t.Fatalf("CurrentBook: %v", err)
	}
	if book.VolumeID != "vol-2" || book.Title != "Cien años de soledad" {
		t.Fatalf("unexpected current book: %+v", book)
	}
}

func TestCurrentBookSyncDoesNotSkipOtherBooks(t *testing.T) {
	dbPath := createTestKoboDB(t)
	ctx := context.Background()
	var st state.SyncState

	// 1. Sync only the currently open book (vol-2, whose highlight is at 14:30).
	cur, err := kobo.CurrentBook(ctx, dbPath)
	if err != nil {
		t.Fatalf("CurrentBook: %v", err)
	}
	bookRes, err := kobo.ReadHighlights(ctx, dbPath, kobo.ReadOptions{
		VolumeID:      cur.VolumeID,
		GlobalSince:   st.LastSyncTimestamp,
		CursorForBook: st.CursorForBook,
	})
	if err != nil {
		t.Fatalf("ReadHighlights current book: %v", err)
	}
	if len(bookRes.Highlights) != 1 || bookRes.Highlights[0].Text != "estirpe" {
		t.Fatalf("expected only vol-2 highlight 'estirpe', got %+v", bookRes.Highlights)
	}
	st.MarkBookSynced(cur.VolumeID, bookRes.LatestTimestamp)

	// 2. Sync all books -> must return the 2 earlier highlights from vol-1 and NOT re-send vol-2.
	allRes, err := kobo.ReadHighlights(ctx, dbPath, kobo.ReadOptions{
		GlobalSince:   st.LastSyncTimestamp,
		CursorForBook: st.CursorForBook,
	})
	if err != nil {
		t.Fatalf("ReadHighlights all books: %v", err)
	}
	if len(allRes.Highlights) != 2 {
		t.Fatalf("expected 2 highlights from vol-1, got %d: %+v", len(allRes.Highlights), allRes.Highlights)
	}
	if allRes.Highlights[0].Text != "madrugar" || allRes.Highlights[1].Text != "aprovechar" {
		t.Fatalf("unexpected vol-1 highlights: %+v", allRes.Highlights)
	}
	st.MarkAllSynced(allRes.LatestTimestamp)

	// 3. Subsequent all-books sync -> 0 highlights (vol-2's 14:30 cursor was preserved!).
	noneRes, err := kobo.ReadHighlights(ctx, dbPath, kobo.ReadOptions{
		GlobalSince:   st.MinCursor(),
		CursorForBook: st.CursorForBook,
	})
	if err != nil {
		t.Fatalf("ReadHighlights caught up: %v", err)
	}
	if len(noneRes.Highlights) != 0 {
		t.Fatalf("expected 0 highlights, got %d: %+v", len(noneRes.Highlights), noneRes.Highlights)
	}

	// 4. Resetting only vol-2 re-exposes vol-2 while keeping vol-1 skipped.
	st.ResetBook("vol-2")
	resetBookRes, err := kobo.ReadHighlights(ctx, dbPath, kobo.ReadOptions{
		VolumeID:      "vol-2",
		GlobalSince:   st.MinCursor(),
		CursorForBook: st.CursorForBook,
	})
	if err != nil {
		t.Fatalf("ReadHighlights after ResetBook: %v", err)
	}
	if len(resetBookRes.Highlights) != 1 || resetBookRes.Highlights[0].Text != "estirpe" {
		t.Fatalf("expected vol-2 highlight after ResetBook, got %+v", resetBookRes.Highlights)
	}

	// All-books sync while vol-2 is reset should also only return vol-2 (not vol-1).
	resetAllView, err := kobo.ReadHighlights(ctx, dbPath, kobo.ReadOptions{
		GlobalSince:   st.MinCursor(),
		CursorForBook: st.CursorForBook,
	})
	if err != nil {
		t.Fatalf("ReadHighlights all-books after ResetBook: %v", err)
	}
	if len(resetAllView.Highlights) != 1 || resetAllView.Highlights[0].Text != "estirpe" {
		t.Fatalf("expected only reset vol-2 highlight in all-books view, got %+v", resetAllView.Highlights)
	}
}
