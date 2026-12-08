// Package kobo reads highlights from a Kobo e-reader's KoboReader.sqlite
// database in strict read-only mode, optionally extracting surrounding text
// context from sideloaded EPUB/KEPUB archives.
package kobo

import (
	"context"
	"database/sql"
	"errors"
	"fmt"
	"net/url"
	"os"
	"path/filepath"
	"strings"
	"time"

	_ "modernc.org/sqlite"

	"github.com/anki-sync/kobo-nickel/internal/protocol"
)

const currentBookQuery = `
SELECT
	ContentID,
	COALESCE(NULLIF(TRIM(Title), ''), ContentID)
FROM content
WHERE ContentType = 6
  AND DateLastRead IS NOT NULL
  AND TRIM(DateLastRead) != ''
ORDER BY DateLastRead DESC
LIMIT 1
`

// Book identifies a book in KoboReader.sqlite.
type Book struct {
	VolumeID string
	Title    string
}

// ReadOptions filters which highlights are extracted from KoboReader.sqlite.
type ReadOptions struct {
	// VolumeID limits extraction to a single book when non-empty.
	VolumeID string
	// GlobalSince is the minimum DateCreated timestamp used in the SQL query.
	GlobalSince string
	// CursorForBook optionally returns a per-book DateCreated cursor. Rows with
	// DateCreated <= CursorForBook(volumeID) are skipped.
	CursorForBook func(volumeID string) string
	// OnboardRoot maps Kobo's "file:///mnt/onboard/" URIs when reading EPUB files
	// for context extraction. Defaults to "/mnt/onboard" (override with e.g. "E:\"
	// when testing against a USB-mounted Kobo on Windows).
	OnboardRoot string
	// ContextWords sets how many words before and after a highlight are captured.
	// Zero defaults to 5; negative disables context extraction.
	ContextWords int
}

// ReadResult holds the extracted highlights along with the raw database
// timestamp of the newest highlight for checkpointing state.json.
type ReadResult struct {
	Highlights      []protocol.Highlight
	LatestTimestamp string
}

// CurrentBook returns the most recently read book in KoboReader.sqlite (the
// book currently open in Nickel's reader).
func CurrentBook(ctx context.Context, dbPath string) (Book, error) {
	db, err := openReadOnly(dbPath)
	if err != nil {
		return Book{}, err
	}
	defer db.Close()

	var book Book
	err = db.QueryRowContext(ctx, currentBookQuery).Scan(&book.VolumeID, &book.Title)
	if err != nil {
		if errors.Is(err, sql.ErrNoRows) {
			return Book{}, fmt.Errorf("no recently read book found in %q", dbPath)
		}
		return Book{}, fmt.Errorf("query current book: %w", err)
	}
	book.Title = strings.TrimSpace(book.Title)
	return book, nil
}

// ReadHighlights opens dbPath in read-only mode (?mode=ro) and returns all
// non-empty highlights matching opts.
func ReadHighlights(ctx context.Context, dbPath string, opts ReadOptions) (ReadResult, error) {
	db, err := openReadOnly(dbPath)
	if err != nil {
		return ReadResult{}, err
	}
	defer db.Close()

	querySince := opts.GlobalSince
	if opts.VolumeID != "" && opts.CursorForBook != nil {
		// Use the book's exact cursor so a per-book reset ("") overrides a
		// newer global watermark.
		querySince = opts.CursorForBook(opts.VolumeID)
	}

	cols := bookmarkColumns(ctx, db)
	query := buildHighlightsQuery(cols)

	rows, err := db.QueryContext(ctx, query, opts.VolumeID, opts.VolumeID, querySince, querySince)
	if err != nil {
		return ReadResult{}, fmt.Errorf("query kobo highlights: %w", err)
	}
	defer rows.Close()

	var extractor *epubContextExtractor
	if opts.ContextWords >= 0 {
		extractor = newEPUBContextExtractor(opts.OnboardRoot, opts.ContextWords)
		defer extractor.Close()
	}

	var result ReadResult
	for rows.Next() {
		var (
			volumeID           string
			contentID          string
			text               string
			annotation         string
			contextString      string
			startContainerPath string
			startOffset        int
			bookTitle          string
			rawCreated         string
		)
		if err := rows.Scan(
			&volumeID,
			&contentID,
			&text,
			&annotation,
			&contextString,
			&startContainerPath,
			&startOffset,
			&bookTitle,
			&rawCreated,
		); err != nil {
			return ReadResult{}, fmt.Errorf("scan highlight row: %w", err)
		}

		if opts.CursorForBook != nil {
			if bookCursor := opts.CursorForBook(volumeID); bookCursor != "" && rawCreated <= bookCursor {
				continue
			}
		}

		trimmedText := strings.TrimSpace(text)
		if trimmedText == "" {
			continue
		}

		var snippet string
		if extractor != nil {
			snippet = extractor.Extract(contextRequest{
				VolumeID:           volumeID,
				ContentID:          contentID,
				Text:               trimmedText,
				ContextString:      contextString,
				StartContainerPath: startContainerPath,
				StartOffset:        startOffset,
			})
		}

		result.Highlights = append(result.Highlights, protocol.Highlight{
			Text:       trimmedText,
			Annotation: strings.TrimSpace(annotation),
			Context:    snippet,
			BookTitle:  strings.TrimSpace(bookTitle),
			CreatedAt:  normalizeTimestamp(rawCreated),
		})
		if rawCreated > result.LatestTimestamp {
			result.LatestTimestamp = rawCreated
		}
	}

	if err := rows.Err(); err != nil {
		return ReadResult{}, fmt.Errorf("iterate highlight rows: %w", err)
	}

	return result, nil
}

func bookmarkColumns(ctx context.Context, db *sql.DB) map[string]bool {
	cols := make(map[string]bool)
	rows, err := db.QueryContext(ctx, `PRAGMA table_info(Bookmark)`)
	if err != nil {
		return cols
	}
	defer rows.Close()

	for rows.Next() {
		var (
			cid       int
			name      string
			colType   string
			notNull   int
			dfltValue sql.NullString
			pk        int
		)
		if err := rows.Scan(&cid, &name, &colType, &notNull, &dfltValue, &pk); err == nil {
			cols[strings.ToLower(name)] = true
		}
	}
	return cols
}

func buildHighlightsQuery(cols map[string]bool) string {
	strCol := func(name string) string {
		if cols[strings.ToLower(name)] {
			return fmt.Sprintf("COALESCE(b.%s, '')", name)
		}
		return "''"
	}
	intCol := func(name string) string {
		if cols[strings.ToLower(name)] {
			return fmt.Sprintf("COALESCE(b.%s, 0)", name)
		}
		return "0"
	}

	return fmt.Sprintf(`
SELECT
	b.VolumeID,
	%s,
	b.Text,
	COALESCE(b.Annotation, ''),
	%s,
	%s,
	%s,
	COALESCE(NULLIF(TRIM(c.Title), ''), NULLIF(TRIM(b.VolumeID), ''), 'Unknown Book'),
	b.DateCreated
FROM Bookmark b
LEFT JOIN content c ON b.VolumeID = c.ContentID
WHERE b.Text IS NOT NULL
  AND TRIM(b.Text) != ''
  AND (? = '' OR b.VolumeID = ?)
  AND (? = '' OR b.DateCreated > ?)
ORDER BY b.DateCreated ASC
`,
		strCol("ContentID"),
		strCol("ContextString"),
		strCol("StartContainerPath"),
		intCol("StartOffset"),
	)
}

func openReadOnly(dbPath string) (*sql.DB, error) {
	if _, err := os.Stat(dbPath); err != nil {
		return nil, fmt.Errorf("access kobo database %q: %w", dbPath, err)
	}

	dsn, err := buildReadOnlyDSN(dbPath)
	if err != nil {
		return nil, fmt.Errorf("build sqlite DSN for %q: %w", dbPath, err)
	}

	db, err := sql.Open("sqlite", dsn)
	if err != nil {
		return nil, fmt.Errorf("open kobo database %q: %w", dbPath, err)
	}

	// Single connection keeps SQLite read-only resource usage minimal on Kobo.
	db.SetMaxOpenConns(1)
	return db, nil
}

// buildReadOnlyDSN constructs a SQLite URI that opens the database strictly
// read-only (?mode=ro) with a busy timeout so concurrent Nickel reads/writes
// do not cause locking errors or corruption.
func buildReadOnlyDSN(dbPath string) (string, error) {
	absPath, err := filepath.Abs(dbPath)
	if err != nil {
		return "", err
	}

	slashPath := filepath.ToSlash(absPath)
	// Ensure Windows drive paths (e.g. "D:/path/db.sqlite") have a leading slash
	// so url.URL produces "file:///D:/path/db.sqlite?mode=ro...".
	if !strings.HasPrefix(slashPath, "/") {
		slashPath = "/" + slashPath
	}

	u := &url.URL{
		Scheme:   "file",
		Path:     slashPath,
		RawQuery: "mode=ro&_pragma=busy_timeout(5000)&_pragma=query_only(ON)",
	}
	return u.String(), nil
}

// koboTimestampLayouts lists timestamp formats observed in KoboReader.sqlite.
var koboTimestampLayouts = []string{
	time.RFC3339Nano,
	time.RFC3339,
	"2006-01-02T15:04:05.999999999",
	"2006-01-02T15:04:05",
	"2006-01-02 15:04:05.999999999",
	"2006-01-02 15:04:05",
}

// normalizeTimestamp converts Kobo's UTC timestamp strings (which often omit
// the trailing "Z") to RFC3339 UTC. Unrecognized formats are returned as-is.
func normalizeTimestamp(raw string) string {
	trimmed := strings.TrimSpace(raw)
	for _, layout := range koboTimestampLayouts {
		if t, err := time.Parse(layout, trimmed); err == nil {
			return t.UTC().Format(time.RFC3339)
		}
	}
	return trimmed
}
