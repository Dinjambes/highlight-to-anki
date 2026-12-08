// Command sample-db creates (or appends to) a lightweight SQLite database that
// mirrors KoboReader.sqlite's Bookmark and content tables for local testing.
package main

import (
	"database/sql"
	"flag"
	"fmt"
	"log"
	"time"

	_ "modernc.org/sqlite"
)

const schemaSQL = `
CREATE TABLE IF NOT EXISTS content (
	ContentID    TEXT PRIMARY KEY,
	ContentType  TEXT,
	Title        TEXT,
	DateLastRead TEXT
);

CREATE TABLE IF NOT EXISTS Bookmark (
	BookmarkID   TEXT PRIMARY KEY,
	VolumeID     TEXT,
	Text         TEXT,
	Annotation   TEXT,
	DateCreated  TEXT,
	DateModified TEXT
);
`

func main() {
	outPath := flag.String("out", "sample-kobo.sqlite", "Path to the sample SQLite database")
	appendNew := flag.Bool("append", false, "Append a single new highlight with the current UTC timestamp")
	flag.Parse()

	db, err := sql.Open("sqlite", *outPath)
	if err != nil {
		log.Fatalf("open sqlite database: %v", err)
	}
	defer db.Close()

	if _, err := db.Exec(schemaSQL); err != nil {
		log.Fatalf("initialize schema: %v", err)
	}

	if *appendNew {
		if err := appendHighlight(db); err != nil {
			log.Fatalf("append highlight: %v", err)
		}
		fmt.Printf("Appended a new highlight to %s\n", *outPath)
		return
	}

	if err := seedInitialData(db); err != nil {
		log.Fatalf("seed database: %v", err)
	}
	fmt.Printf("Created sample Kobo database at %s (3 highlights across 2 books + 1 non-highlight bookmark)\n", *outPath)
}

func seedInitialData(db *sql.DB) error {
	baseTime := time.Now().UTC().Add(-10 * time.Minute)
	ts := func(offset time.Duration) string {
		return baseTime.Add(offset).Format("2006-01-02T15:04:05.000")
	}

	// Book 2 has the most recent DateLastRead, simulating it being currently open on Kobo.
	books := []struct {
		id, title, lastRead string
	}{
		{"file:///mnt/onboard/Paulo Coelho/El Alquimista.kepub.epub", "El Alquimista", ts(2 * time.Minute)},
		{"file:///mnt/onboard/Gabriel Garcia Marquez/Cien anos de soledad.kepub.epub", "Cien años de soledad", ts(6 * time.Minute)},
	}
	for _, b := range books {
		_, err := db.Exec(
			`INSERT OR REPLACE INTO content (ContentID, ContentType, Title, DateLastRead) VALUES (?, '6', ?, ?)`,
			b.id, b.title, b.lastRead,
		)
		if err != nil {
			return err
		}
	}

	type row struct {
		id, volumeID, created string
		text, annotation      sql.NullString
	}
	rows := []row{
		{
			id:       "bm-1",
			volumeID: books[0].id,
			text:     sql.NullString{String: "madrugar", Valid: true},
			created:  ts(0),
		},
		{
			id:         "bm-2",
			volumeID:   books[0].id,
			text:       sql.NullString{String: "aprovechar el tiempo", Valid: true},
			annotation: sql.NullString{String: "useful idiom", Valid: true},
			created:    ts(2 * time.Minute),
		},
		{
			id:       "bm-3",
			volumeID: books[1].id,
			text:     sql.NullString{String: "estirpe", Valid: true},
			created:  ts(5 * time.Minute),
		},
		{
			// Pure page dog-ear bookmark (Text IS NULL) — must be ignored by kobo-sync.
			id:       "bm-dogear",
			volumeID: books[1].id,
			text:     sql.NullString{Valid: false},
			created:  ts(6 * time.Minute),
		},
	}

	for _, r := range rows {
		_, err := db.Exec(
			`INSERT OR REPLACE INTO Bookmark (BookmarkID, VolumeID, Text, Annotation, DateCreated, DateModified)
			 VALUES (?, ?, ?, ?, ?, ?)`,
			r.id, r.volumeID, r.text, r.annotation, r.created, r.created,
		)
		if err != nil {
			return err
		}
	}
	return nil
}

func appendHighlight(db *sql.DB) error {
	now := time.Now().UTC()
	ts := now.Format("2006-01-02T15:04:05.000")
	id := fmt.Sprintf("bm-%d", now.UnixNano())

	bookID := "file:///mnt/onboard/Paulo Coelho/El Alquimista.kepub.epub"
	_, err := db.Exec(
		`INSERT OR REPLACE INTO content (ContentID, ContentType, Title, DateLastRead) VALUES (?, '6', ?, ?)`,
		bookID, "El Alquimista", ts,
	)
	if err != nil {
		return err
	}

	_, err = db.Exec(
		`INSERT INTO Bookmark (BookmarkID, VolumeID, Text, Annotation, DateCreated, DateModified)
		 VALUES (?, ?, ?, ?, ?, ?)`,
		id, bookID, "amanecer", "added during incremental sync test", ts, ts,
	)
	return err
}
