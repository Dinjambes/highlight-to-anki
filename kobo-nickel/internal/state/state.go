// Package state manages the local sync checkpoint file on the Kobo.
package state

import (
	"encoding/json"
	"errors"
	"fmt"
	"os"
	"path/filepath"
)

// SyncState stores sync cursors so both all-books syncs and single-book syncs
// (including per-book resets) work together without losing or duplicating
// highlights.
//
// LastSyncTimestamp is the default watermark across all books.
// Books holds per-book overrides keyed by Kobo VolumeID:
//   - a timestamp newer than LastSyncTimestamp (after syncing only that book)
//   - an empty string "" when that book's sync state was explicitly reset
//     while LastSyncTimestamp is non-empty.
type SyncState struct {
	LastSyncTimestamp string            `json:"last_sync_timestamp"`
	Books             map[string]string `json:"books,omitempty"`
}

// CursorForBook returns the effective sync timestamp cursor for volumeID.
// If volumeID has an explicit per-book entry (including "" after a book reset),
// that entry takes precedence over LastSyncTimestamp.
func (s SyncState) CursorForBook(volumeID string) string {
	if bookCursor, ok := s.Books[volumeID]; ok {
		return bookCursor
	}
	return s.LastSyncTimestamp
}

// MinCursor returns the lowest cursor across LastSyncTimestamp and all tracked
// per-book overrides, suitable as the SQL lower bound for an all-books query.
func (s SyncState) MinCursor() string {
	min := s.LastSyncTimestamp
	for _, bookTS := range s.Books {
		if bookTS < min {
			min = bookTS
		}
	}
	return min
}

// MarkBookSynced updates the checkpoint for volumeID after syncing that book
// without advancing the global watermark (so unsynced highlights in other books
// are preserved).
func (s *SyncState) MarkBookSynced(volumeID, timestamp string) {
	if timestamp == "" {
		return
	}
	if timestamp <= s.LastSyncTimestamp {
		// The book is now caught up through its latest highlight, so removing
		// any reset override cleanly returns it to the global watermark.
		delete(s.Books, volumeID)
		if len(s.Books) == 0 {
			s.Books = nil
		}
		return
	}
	if s.Books == nil {
		s.Books = make(map[string]string)
	}
	s.Books[volumeID] = timestamp
}

// MarkAllSynced advances the global watermark across all books and prunes any
// per-book entries that are now covered by the global watermark.
func (s *SyncState) MarkAllSynced(timestamp string) {
	if timestamp > s.LastSyncTimestamp {
		s.LastSyncTimestamp = timestamp
	}
	for vol, bookTS := range s.Books {
		if bookTS <= s.LastSyncTimestamp {
			delete(s.Books, vol)
		}
	}
	if len(s.Books) == 0 {
		s.Books = nil
	}
}

// ResetAll clears the global watermark and all per-book cursors so the next
// sync re-sends every highlight.
func (s *SyncState) ResetAll() {
	s.LastSyncTimestamp = ""
	s.Books = nil
}

// ResetBook clears the sync checkpoint for a single book without affecting
// other books' checkpoints.
func (s *SyncState) ResetBook(volumeID string) {
	if s.LastSyncTimestamp == "" {
		delete(s.Books, volumeID)
		if len(s.Books) == 0 {
			s.Books = nil
		}
		return
	}
	if s.Books == nil {
		s.Books = make(map[string]string)
	}
	// Store an explicit empty override so CursorForBook returns "" instead of
	// falling back to the non-empty global LastSyncTimestamp.
	s.Books[volumeID] = ""
}

// Load reads SyncState from path. If the file does not exist yet, it returns an
// empty SyncState and a nil error so the first run syncs all highlights.
func Load(path string) (SyncState, error) {
	data, err := os.ReadFile(path)
	if err != nil {
		if errors.Is(err, os.ErrNotExist) {
			return SyncState{}, nil
		}
		return SyncState{}, fmt.Errorf("read state file %q: %w", path, err)
	}

	var st SyncState
	if err := json.Unmarshal(data, &st); err != nil {
		return SyncState{}, fmt.Errorf("parse state file %q: %w", path, err)
	}
	return st, nil
}

// Save writes SyncState to path as formatted JSON, creating parent directories
// if needed. It writes to a temporary file first and renames it into place so a
// sudden power loss or crash cannot leave a half-written state file.
func Save(path string, st SyncState) error {
	dir := filepath.Dir(path)
	if err := os.MkdirAll(dir, 0o755); err != nil {
		return fmt.Errorf("create state directory %q: %w", dir, err)
	}

	data, err := json.MarshalIndent(st, "", "  ")
	if err != nil {
		return fmt.Errorf("encode state JSON: %w", err)
	}
	data = append(data, '\n')

	tmpPath := path + ".tmp"
	if err := writeFileSync(tmpPath, data); err != nil {
		return fmt.Errorf("write temporary state file %q: %w", tmpPath, err)
	}

	if err := os.Rename(tmpPath, path); err != nil {
		_ = os.Remove(tmpPath)
		return fmt.Errorf("replace state file %q: %w", path, err)
	}
	return nil
}

func writeFileSync(path string, data []byte) error {
	f, err := os.OpenFile(path, os.O_WRONLY|os.O_CREATE|os.O_TRUNC, 0o644)
	if err != nil {
		return err
	}
	if _, err := f.Write(data); err != nil {
		_ = f.Close()
		return err
	}
	if err := f.Sync(); err != nil {
		_ = f.Close()
		return err
	}
	return f.Close()
}
