package kobo_test

import (
	"archive/zip"
	"context"
	"database/sql"
	"os"
	"path/filepath"
	"strings"
	"testing"

	_ "modernc.org/sqlite"

	"github.com/anki-sync/kobo-nickel/internal/kobo"
)

func writeTestEPUB(t *testing.T, epubPath string, files map[string]string) {
	t.Helper()
	f, err := os.Create(epubPath)
	if err != nil {
		t.Fatalf("create epub %s: %v", epubPath, err)
	}
	defer f.Close()

	zw := zip.NewWriter(f)
	for name, body := range files {
		w, err := zw.Create(name)
		if err != nil {
			t.Fatalf("zip create %s: %v", name, err)
		}
		if _, err := w.Write([]byte(body)); err != nil {
			t.Fatalf("zip write %s: %v", name, err)
		}
	}
	if err := zw.Close(); err != nil {
		t.Fatalf("zip close: %v", err)
	}
}

func TestEPUBContextExtractionWithRepeatedWordDisambiguation(t *testing.T) {
	onboard := t.TempDir()
	epubName := "cuento.epub"
	chapterXHTML := `<?xml version="1.0" encoding="utf-8"?>` +
		`<html xmlns="http://www.w3.org/1999/xhtml"><head><title>Cuento</title></head>` +
		`<body>` +
		`<p>uno dos tres cuatro cinco seis siete ocho nueve diez once casa doce trece catorce quince dieciseis diecisiete dieciocho diecinueve veinte veintiuno veintidos.</p>` +
		`<p>alfa beta gamma delta epsilon zeta eta theta iota kappa lambda casa mu nu xi omicron pi rho sigma tau upsilon phi chi.</p>` +
		`</body></html>`

	writeTestEPUB(t, filepath.Join(onboard, epubName), map[string]string{
		"OEBPS/Text/ch01.xhtml": chapterXHTML,
	})

	dbPath := filepath.Join(t.TempDir(), "KoboReader.sqlite")
	db, err := sql.Open("sqlite", dbPath)
	if err != nil {
		t.Fatalf("open db: %v", err)
	}
	defer db.Close()

	volID := "file:///mnt/onboard/" + epubName
	_, err = db.Exec(`
		CREATE TABLE content (ContentID TEXT PRIMARY KEY, ContentType TEXT, Title TEXT, DateLastRead TEXT);
		CREATE TABLE Bookmark (
			BookmarkID TEXT PRIMARY KEY, VolumeID TEXT, ContentID TEXT,
			StartContainerPath TEXT, StartOffset INTEGER,
			Text TEXT, Annotation TEXT, ContextString TEXT,
			DateCreated TEXT, DateModified TEXT
		);
		INSERT INTO content VALUES (?, '6', 'Cuento', '2026-12-07T10:00:00Z');
		-- /1=html, /2=body, /2=second <p>, /1=text node, offset inside second paragraph
		INSERT INTO Bookmark VALUES (
			'bm-second-casa', ?, ? || '#(1)OEBPS/Text/toc.xhtml',
			'OEBPS/Text/ch01.xhtml#point(/1/2/2/1:65)', 0,
			'casa', '', NULL, '2026-12-07T10:01:00.000', '2026-12-07T10:01:00.000'
		);
	`, volID, volID, volID)
	if err != nil {
		t.Fatalf("seed db: %v", err)
	}

	res, err := kobo.ReadHighlights(context.Background(), dbPath, kobo.ReadOptions{
		OnboardRoot:  onboard,
		ContextWords: 5,
	})
	if err != nil {
		t.Fatalf("ReadHighlights: %v", err)
	}
	if len(res.Highlights) != 1 {
		t.Fatalf("expected 1 highlight, got %d", len(res.Highlights))
	}

	got := res.Highlights[0].Context
	want := "eta theta iota kappa lambda casa mu nu xi omicron pi"
	if got != want {
		t.Fatalf("wrong context:\n got: %q\nwant: %q", got, want)
	}
}

func TestKEPUBContextExtractionBySpanID(t *testing.T) {
	onboard := t.TempDir()
	epubName := "novela.kepub.epub"
	chapterXHTML := `<?xml version="1.0" encoding="utf-8"?>` +
		`<html xmlns="http://www.w3.org/1999/xhtml"><head><title>Novela</title></head><body>` +
		`<p><span id="kobo.1.1">Antes de salir rumbo al mercado temprano por la mañana siempre</span> ` +
		`<span id="kobo.1.2">solía</span> ` +
		`<span id="kobo.1.3">tomar un café caliente con pan tostado junto a la ventana.</span></p>` +
		`</body></html>`

	writeTestEPUB(t, filepath.Join(onboard, epubName), map[string]string{
		"OEBPS/Text/ch02.xhtml": chapterXHTML,
	})

	dbPath := filepath.Join(t.TempDir(), "KoboReader.sqlite")
	db, err := sql.Open("sqlite", dbPath)
	if err != nil {
		t.Fatalf("open db: %v", err)
	}
	defer db.Close()

	volID := "file:///mnt/onboard/" + epubName
	_, err = db.Exec(`
		CREATE TABLE content (ContentID TEXT PRIMARY KEY, ContentType TEXT, Title TEXT, DateLastRead TEXT);
		CREATE TABLE Bookmark (
			BookmarkID TEXT PRIMARY KEY, VolumeID TEXT, ContentID TEXT,
			StartContainerPath TEXT, StartOffset INTEGER,
			Text TEXT, Annotation TEXT, ContextString TEXT,
			DateCreated TEXT, DateModified TEXT
		);
		INSERT INTO content VALUES (?, '6', 'Novela', '2026-12-07T10:00:00Z');
		INSERT INTO Bookmark VALUES (
			'bm-kepub', ?, ? || '#(2)OEBPS/Text/ch02.xhtml',
			'span#kobo.1.2', 0,
			'solía', '', NULL, '2026-12-07T10:02:00.000', '2026-12-07T10:02:00.000'
		);
	`, volID, volID, volID)
	if err != nil {
		t.Fatalf("seed db: %v", err)
	}

	res, err := kobo.ReadHighlights(context.Background(), dbPath, kobo.ReadOptions{
		OnboardRoot:  onboard,
		ContextWords: 5,
	})
	if err != nil {
		t.Fatalf("ReadHighlights: %v", err)
	}
	got := res.Highlights[0].Context
	if !strings.Contains(got, "siempre solía tomar un café") {
		t.Fatalf("unexpected KEPUB context: %q", got)
	}
	if len(strings.Fields(got)) != 11 {
		t.Fatalf("expected 5 + 1 + 5 = 11 words, got %d (%q)", len(strings.Fields(got)), got)
	}
}

func TestContextStringReusedAndCoordinatesIgnored(t *testing.T) {
	dbPath := filepath.Join(t.TempDir(), "KoboReader.sqlite")
	db, err := sql.Open("sqlite", dbPath)
	if err != nil {
		t.Fatalf("open db: %v", err)
	}
	defer db.Close()

	fullCtx := "w0 w1 w2 w3 w4 w5 w6 w7 w8 w9 w10 madrugar a1 a2 a3 a4 a5 a6 a7 a8 a9 a10 a11"
	_, err = db.Exec(`
		CREATE TABLE content (ContentID TEXT PRIMARY KEY, ContentType TEXT, Title TEXT, DateLastRead TEXT);
		CREATE TABLE Bookmark (
			BookmarkID TEXT PRIMARY KEY, VolumeID TEXT, ContentID TEXT,
			StartContainerPath TEXT, StartOffset INTEGER,
			Text TEXT, Annotation TEXT, ContextString TEXT,
			DateCreated TEXT, DateModified TEXT
		);
		INSERT INTO content VALUES ('drm-uuid-1', '6', 'Store Book', '2026-12-07T10:00:00Z');
		INSERT INTO Bookmark VALUES ('b1', 'drm-uuid-1', '', '', 0, 'madrugar', '', ?, '2026-12-07T10:01:00.000', '2026-12-07T10:01:00.000');
		INSERT INTO Bookmark VALUES ('b2', 'drm-uuid-1', '', '', 0, 'amanecer', '', 'OEBPS/ch1.xhtml#point(/1/2:0)', '2026-12-07T10:02:00.000', '2026-12-07T10:02:00.000');
		INSERT INTO Bookmark VALUES ('b3', 'drm-uuid-1', '', '', 0, 'estirpe', '', 'corta frase estirpe final', '2026-12-07T10:03:00.000', '2026-12-07T10:03:00.000');
	`, fullCtx)
	if err != nil {
		t.Fatalf("seed db: %v", err)
	}

	res, err := kobo.ReadHighlights(context.Background(), dbPath, kobo.ReadOptions{
		OnboardRoot:  t.TempDir(),
		ContextWords: 5,
	})
	if err != nil {
		t.Fatalf("ReadHighlights: %v", err)
	}
	if got := res.Highlights[0].Context; got != "w6 w7 w8 w9 w10 madrugar a1 a2 a3 a4 a5" {
		t.Fatalf("expected trimmed ±5 words from ContextString, got %q", got)
	}
	if got := res.Highlights[1].Context; got != "" {
		t.Fatalf("expected coordinate-only ContextString to be ignored, got %q", got)
	}
	if got := res.Highlights[2].Context; got != "corta frase estirpe final" {
		t.Fatalf("expected partial ContextString fallback for missing/DRM book, got %q", got)
	}
}
