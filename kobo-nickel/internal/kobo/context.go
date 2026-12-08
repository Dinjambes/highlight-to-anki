package kobo

import (
	"archive/zip"
	"bytes"
	"encoding/xml"
	"io"
	"net/url"
	"os"
	"path/filepath"
	"regexp"
	"strconv"
	"strings"
	"unicode"
)

const (
	// defaultContextWords is the number of words captured before and after a highlight.
	defaultContextWords = 5
	// koboOnboardPrefix is the URI prefix used by Kobo for sideloaded books.
	koboOnboardPrefix = "file:///mnt/onboard/"
	// defaultOnboardRoot is the mount point of user storage on Kobo devices.
	defaultOnboardRoot = "/mnt/onboard"
	// maxChapterBytes guards against unexpectedly huge entries inside corrupted ZIPs.
	maxChapterBytes = 8 << 20 // 8 MiB
)

var (
	rmsdkPointPattern = regexp.MustCompile(`^point\((/[\d/]+):(\d+)\)$`)
	kepubIDPattern    = regexp.MustCompile(`#([A-Za-z0-9_.\-:]+)$`)
	kepubXPathID      = regexp.MustCompile(`@id=["']([^"']+)["']`)
	contentIDFileHint = regexp.MustCompile(`#\([^)]*\)(.+)$`)
)

// blockElements trigger a space boundary when flattening XHTML into plain text
// so words across adjacent paragraphs or list items never merge together.
var blockElements = map[string]bool{
	"address": true, "article": true, "aside": true, "blockquote": true,
	"br": true, "dd": true, "div": true, "dl": true, "dt": true,
	"figcaption": true, "figure": true, "footer": true, "h1": true,
	"h2": true, "h3": true, "h4": true, "h5": true, "h6": true,
	"header": true, "hr": true, "li": true, "main": true, "nav": true,
	"ol": true, "p": true, "pre": true, "section": true, "table": true,
	"td": true, "th": true, "tr": true, "ul": true,
}

// skipTextElements hold metadata/styling whose text should never appear in
// context snippets, though their element nodes still count for DOM indexing.
var skipTextElements = map[string]bool{
	"head": true, "script": true, "style": true, "title": true,
}

type contextRequest struct {
	VolumeID           string
	ContentID          string
	Text               string
	ContextString      string
	StartContainerPath string
	StartOffset        int
}

// epubContextExtractor caches opened EPUB ZIP files and parsed chapter DOMs
// across a single ReadHighlights run so syncing dozens of highlights stays fast.
type epubContextExtractor struct {
	onboardRoot string
	windowWords int
	zips        map[string]*zip.ReadCloser
	chapters    map[string]*parsedChapter
}

func newEPUBContextExtractor(onboardRoot string, windowWords int) *epubContextExtractor {
	if onboardRoot == "" {
		onboardRoot = defaultOnboardRoot
	}
	if windowWords <= 0 {
		windowWords = defaultContextWords
	}
	return &epubContextExtractor{
		onboardRoot: onboardRoot,
		windowWords: windowWords,
		zips:        make(map[string]*zip.ReadCloser),
		chapters:    make(map[string]*parsedChapter),
	}
}

func (e *epubContextExtractor) Close() {
	for _, z := range e.zips {
		if z != nil {
			_ = z.Close()
		}
	}
	e.zips = nil
	e.chapters = nil
}

// Extract returns up to ±windowWords surrounding req.Text.
//
// Resolution order:
//  1. If Bookmark.ContextString already holds clean surrounding prose with at
//     least windowWords before and after the highlight, trim and return it
//     without opening the EPUB archive.
//  2. Extract directly from sideloaded .epub / .kepub.epub using StartContainerPath
//     (exact Adobe RMSDK #point or KEPUB span ID) with a chapter text fallback.
//  3. Fall back to trimmed Bookmark.ContextString if it contains usable prose.
//  4. Return "" for DRM-protected, missing, or unsupported book formats.
func (e *epubContextExtractor) Extract(req contextRequest) string {
	trimmedText := strings.TrimSpace(req.Text)
	if trimmedText == "" {
		return ""
	}

	// 1. Check whether Kobo's ContextString already holds sufficient prose context.
	dbCtx := cleanContextString(req.ContextString)
	if dbCtx != "" {
		if snippet, before, after, ok := sliceContextWindow(dbCtx, trimmedText, -1, e.windowWords); ok {
			if before >= e.windowWords && after >= e.windowWords {
				return snippet
			}
		}
	}

	// 2. Try extracting from the EPUB/KEPUB archive on disk.
	if epubCtx := e.extractFromEPUB(req, trimmedText); epubCtx != "" {
		return epubCtx
	}

	// 3. Fall back to partial ContextString from SQLite (e.g., if the book is DRM-locked).
	if dbCtx != "" {
		if snippet, _, _, ok := sliceContextWindow(dbCtx, trimmedText, -1, e.windowWords); ok {
			return snippet
		}
		return dbCtx
	}

	return ""
}

func (e *epubContextExtractor) extractFromEPUB(req contextRequest, highlightText string) string {
	localPath, ok := resolveBookFilePath(req.VolumeID, e.onboardRoot)
	if !ok {
		return ""
	}

	lower := strings.ToLower(localPath)
	if !strings.HasSuffix(lower, ".epub") {
		return ""
	}

	chapterPath, fragment := resolveChapterAndFragment(req.StartContainerPath, req.ContentID)
	if chapterPath == "" {
		return ""
	}

	chapter, ok := e.loadChapter(localPath, chapterPath)
	if !ok || chapter == nil || chapter.plainText == "" {
		return ""
	}

	anchor := chapter.resolveAnchor(fragment, req.StartOffset)
	if snippet, _, _, found := sliceContextWindow(chapter.plainText, highlightText, anchor, e.windowWords); found {
		return snippet
	}

	// If StartContainerPath pointed cleanly to a node (even when highlight text
	// differed slightly due to soft hyphens/ligatures), slice around the anchor.
	if anchor >= 0 {
		return sliceAroundOffset(chapter.plainText, anchor, e.windowWords)
	}
	return ""
}

func (e *epubContextExtractor) loadChapter(epubPath, chapterPath string) (*parsedChapter, bool) {
	cacheKey := epubPath + "\x00" + chapterPath
	if ch, exists := e.chapters[cacheKey]; exists {
		return ch, ch != nil
	}

	zr, exists := e.zips[epubPath]
	if !exists {
		opened, err := zip.OpenReader(epubPath)
		if err != nil {
			// Cache negative result so we don't retry DRM/missing files per highlight.
			e.zips[epubPath] = nil
			e.chapters[cacheKey] = nil
			return nil, false
		}
		zr = opened
		e.zips[epubPath] = zr
	}
	if zr == nil {
		e.chapters[cacheKey] = nil
		return nil, false
	}

	entry := findZipEntry(zr.File, chapterPath)
	if entry == nil {
		e.chapters[cacheKey] = nil
		return nil, false
	}

	rc, err := entry.Open()
	if err != nil {
		e.chapters[cacheKey] = nil
		return nil, false
	}
	defer rc.Close()

	raw, err := io.ReadAll(io.LimitReader(rc, maxChapterBytes))
	if err != nil {
		e.chapters[cacheKey] = nil
		return nil, false
	}

	ch := parseXHTMLChapter(raw)
	e.chapters[cacheKey] = ch
	return ch, ch != nil
}

func findZipEntry(files []*zip.File, target string) *zip.File {
	cleanTarget := strings.TrimPrefix(filepath.ToSlash(target), "/")
	if decoded, err := url.PathUnescape(cleanTarget); err == nil {
		cleanTarget = decoded
	}

	for _, f := range files {
		if f.Name == cleanTarget {
			return f
		}
	}
	lowerTarget := strings.ToLower(cleanTarget)
	for _, f := range files {
		if strings.ToLower(f.Name) == lowerTarget {
			return f
		}
	}
	// Last resort: match suffix when paths omit a leading OEBPS/ prefix.
	suffix := "/" + lowerTarget
	for _, f := range files {
		if strings.HasSuffix(strings.ToLower(f.Name), suffix) {
			return f
		}
	}
	return nil
}

// resolveBookFilePath converts a Kobo VolumeID (e.g. "file:///mnt/onboard/Book.epub")
// into a local filesystem path rooted at onboardRoot.
func resolveBookFilePath(volumeID, onboardRoot string) (string, bool) {
	if !strings.HasPrefix(volumeID, koboOnboardPrefix) {
		return "", false
	}
	rel := strings.TrimPrefix(volumeID, koboOnboardPrefix)
	if rel == "" {
		return "", false
	}

	// Kobo usually stores unescaped UTF-8 paths in VolumeID, though some versions
	// percent-encode spaces/characters. Try literal first, then URL-unescaped.
	literal := filepath.Join(onboardRoot, filepath.FromSlash(rel))
	if _, err := os.Stat(literal); err == nil {
		return literal, true
	}
	if unescaped, err := url.PathUnescape(rel); err == nil && unescaped != rel {
		candidate := filepath.Join(onboardRoot, filepath.FromSlash(unescaped))
		if _, err := os.Stat(candidate); err == nil {
			return candidate, true
		}
	}
	return "", false
}

// resolveChapterAndFragment extracts the internal EPUB XHTML path and DOM
// pointer fragment from StartContainerPath (preferred) and ContentID (fallback).
func resolveChapterAndFragment(startContainerPath, contentID string) (string, string) {
	sp := strings.TrimSpace(startContainerPath)

	// Standard Adobe RMSDK EPUB format:
	//   "OEBPS/Text/part0066.xhtml#point(/1/2/2/10/23:8)"
	if idx := strings.IndexByte(sp, '#'); idx > 0 {
		left := sp[:idx]
		right := sp[idx+1:]
		if strings.Contains(left, ".htm") || strings.Contains(left, ".xml") || strings.Contains(left, "/") {
			return left, right
		}
	}

	// Sideloaded KEPUB format:
	//   ContentID: "file:///mnt/onboard/book.kepub.epub#(3)OEBPS/Text/ch01.xhtml"
	//              or "file:///mnt/onboard/book.kepub.epub!OEBPS!Text/ch01.xhtml"
	//   StartContainerPath: "span#kobo.42.1" or "/body/p[3]/span[@id='kobo.42.1']"
	chapter := extractChapterFromContentID(contentID)
	return chapter, sp
}

func extractChapterFromContentID(contentID string) string {
	if m := contentIDFileHint.FindStringSubmatch(contentID); len(m) == 2 {
		return strings.SplitN(m[1], "#", 2)[0]
	}
	if bang := strings.IndexByte(contentID, '!'); bang >= 0 {
		rest := contentID[bang+1:]
		rest = strings.ReplaceAll(rest, "!", "/")
		return strings.SplitN(rest, "#", 2)[0]
	}
	if hash := strings.IndexByte(contentID, '#'); hash >= 0 {
		return contentID[hash+1:]
	}
	return ""
}

// cleanContextString rejects empty values or coordinate-only strings so only
// genuine prose from Bookmark.ContextString is accepted.
func cleanContextString(raw string) string {
	s := strings.TrimSpace(raw)
	if s == "" {
		return ""
	}
	if strings.Contains(s, "#point(") || strings.HasPrefix(s, "point(") {
		return ""
	}
	return strings.Join(strings.Fields(s), " ")
}

// --- Lightweight XHTML DOM & flattened plain-text mapping ---

type domNode struct {
	isText     bool
	tag        string
	id         string
	rawText    string
	children   []*domNode
	plainStart int // byte offset in parsedChapter.plainText
	plainEnd   int
}

type parsedChapter struct {
	root      *domNode
	byID      map[string]*domNode
	plainText string
}

func parseXHTMLChapter(raw []byte) *parsedChapter {
	dec := xml.NewDecoder(bytes.NewReader(raw))
	dec.Strict = false
	dec.AutoClose = xml.HTMLAutoClose
	dec.Entity = xml.HTMLEntity

	var (
		root      *domNode
		stack     []*domNode
		byID      = make(map[string]*domNode)
		plainBuf  strings.Builder
		skipDepth int
	)

	appendSpaceIfNeeded := func() {
		s := plainBuf.String()
		if len(s) == 0 {
			return
		}
		last := s[len(s)-1]
		if last != ' ' && last != '\n' && last != '\t' {
			plainBuf.WriteByte(' ')
		}
	}

	for {
		tok, err := dec.Token()
		if err != nil {
			break
		}

		switch t := tok.(type) {
		case xml.StartElement:
			tag := strings.ToLower(t.Name.Local)
			node := &domNode{
				tag:        tag,
				plainStart: plainBuf.Len(),
			}
			for _, attr := range t.Attr {
				if strings.ToLower(attr.Name.Local) == "id" && attr.Value != "" {
					node.id = attr.Value
					byID[attr.Value] = node
				}
			}

			if len(stack) == 0 {
				if root == nil {
					root = node
				}
			} else {
				parent := stack[len(stack)-1]
				parent.children = append(parent.children, node)
			}
			stack = append(stack, node)

			if skipTextElements[tag] {
				skipDepth++
			} else if blockElements[tag] {
				appendSpaceIfNeeded()
			}

		case xml.EndElement:
			if len(stack) == 0 {
				continue
			}
			tag := strings.ToLower(t.Name.Local)
			// Pop back to matching open tag when non-strict parsing closes skipped tags.
			matchIdx := -1
			for i := len(stack) - 1; i >= 0; i-- {
				if stack[i].tag == tag {
					matchIdx = i
					break
				}
			}
			if matchIdx < 0 {
				continue
			}
			for i := len(stack) - 1; i >= matchIdx; i-- {
				popped := stack[i]
				popped.plainEnd = plainBuf.Len()
				if skipTextElements[popped.tag] && skipDepth > 0 {
					skipDepth--
				} else if blockElements[popped.tag] {
					appendSpaceIfNeeded()
				}
			}
			stack = stack[:matchIdx]

		case xml.CharData:
			if len(stack) == 0 {
				continue
			}
			text := string(t)
			parent := stack[len(stack)-1]

			// Merge adjacent CharData slices (xml.Decoder may split around entities
			// like &nbsp; or &mdash; while RMSDK treats them as a single DOM text node).
			var textNode *domNode
			if n := len(parent.children); n > 0 && parent.children[n-1].isText {
				textNode = parent.children[n-1]
				textNode.rawText += text
			} else {
				textNode = &domNode{
					isText:     true,
					rawText:    text,
					plainStart: plainBuf.Len(),
				}
				parent.children = append(parent.children, textNode)
			}

			if skipDepth == 0 {
				plainBuf.WriteString(text)
			}
			textNode.plainEnd = plainBuf.Len()
		}
	}

	if root == nil {
		return nil
	}
	return &parsedChapter{
		root:      root,
		byID:      byID,
		plainText: plainBuf.String(),
	}
}

func (c *parsedChapter) resolveAnchor(fragment string, fallbackOffset int) int {
	frag := strings.TrimSpace(fragment)
	if frag == "" {
		return -1
	}

	// 1. Adobe RMSDK EPUB coordinate: "point(/1/4/100/1:12)"
	if m := rmsdkPointPattern.FindStringSubmatch(frag); len(m) == 3 {
		stepsRaw := strings.Split(strings.Trim(m[1], "/"), "/")
		offset, err := strconv.Atoi(m[2])
		if err != nil {
			offset = 0
		}
		node := c.root
		for i := 1; i < len(stepsRaw); i++ {
			step, convErr := strconv.Atoi(stepsRaw[i])
			if convErr != nil || step < 1 || step > len(node.children) {
				// Return the nearest valid ancestor position rather than losing precision.
				return node.plainStart
			}
			node = node.children[step-1]
		}
		return clampAnchor(node, offset, len(c.plainText))
	}

	// 2. KEPUB span/element ID: "span#kobo.42.1" or "...[@id='kobo.42.1']"
	if m := kepubIDPattern.FindStringSubmatch(frag); len(m) == 2 {
		if node, ok := c.byID[m[1]]; ok {
			return clampAnchor(node, fallbackOffset, len(c.plainText))
		}
	}
	if m := kepubXPathID.FindStringSubmatch(frag); len(m) == 2 {
		if node, ok := c.byID[m[1]]; ok {
			return clampAnchor(node, fallbackOffset, len(c.plainText))
		}
	}
	if node, ok := c.byID[frag]; ok {
		return clampAnchor(node, fallbackOffset, len(c.plainText))
	}

	return -1
}

func clampAnchor(node *domNode, runeOffset, maxLen int) int {
	pos := node.plainStart
	if runeOffset > 0 && node.rawText != "" {
		// Convert rune offset to approximate byte offset within the text node.
		bytesAdvanced := 0
		count := 0
		for _, r := range node.rawText {
			if count >= runeOffset {
				break
			}
			bytesAdvanced += len(string(r))
			count++
		}
		pos += bytesAdvanced
	}
	if pos > node.plainEnd && node.plainEnd > node.plainStart {
		pos = node.plainEnd
	}
	if pos < 0 {
		return 0
	}
	if pos > maxLen {
		return maxLen
	}
	return pos
}

// --- Word tokenization & ±N window slicing ---

type wordSpan struct {
	text       string
	origStart  int // byte index in original plainText
	origEnd    int
	normStart  int // byte index in single-space normalized text
	normEnd    int
}

func tokenizeWords(plainText string) ([]wordSpan, string) {
	var (
		spans   []wordSpan
		normBuf strings.Builder
		inWord  bool
		start   int
	)

	flush := func(end int) {
		word := plainText[start:end]
		if len(spans) > 0 {
			normBuf.WriteByte(' ')
		}
		nStart := normBuf.Len()
		normBuf.WriteString(word)
		nEnd := normBuf.Len()
		spans = append(spans, wordSpan{
			text:      word,
			origStart: start,
			origEnd:   end,
			normStart: nStart,
			normEnd:   nEnd,
		})
	}

	for i, r := range plainText {
		if unicode.IsSpace(r) {
			if inWord {
				flush(i)
				inWord = false
			}
		} else if !inWord {
			start = i
			inWord = true
		}
	}
	if inWord {
		flush(len(plainText))
	}
	return spans, normBuf.String()
}

// sliceContextWindow locates needle in plainText (picking the match closest to
// origAnchor when origAnchor >= 0) and returns up to windowWords before and
// after the matched word span, along with exact before/after word counts.
func sliceContextWindow(plainText, needle string, origAnchor, windowWords int) (snippet string, beforeCount, afterCount int, found bool) {
	normNeedle := strings.Join(strings.Fields(needle), " ")
	if normNeedle == "" {
		return "", 0, 0, false
	}

	spans, normText := tokenizeWords(plainText)
	if len(spans) == 0 {
		return "", 0, 0, false
	}

	matchStart := findBestMatch(normText, normNeedle, spans, origAnchor)
	if matchStart < 0 {
		// Retry case-insensitively when chapter styling uses small-caps/uppercase,
		// guarding byte-offset alignment if lowercasing changes UTF-8 lengths.
		lowerText := strings.ToLower(normText)
		lowerNeedle := strings.ToLower(normNeedle)
		if len(lowerText) == len(normText) && len(lowerNeedle) == len(normNeedle) {
			matchStart = findBestMatch(lowerText, lowerNeedle, spans, origAnchor)
		}
	}
	if matchStart < 0 {
		return "", 0, 0, false
	}
	matchEnd := matchStart + len(normNeedle)

	firstIdx := -1
	lastIdx := -1
	for i, sp := range spans {
		if sp.normEnd > matchStart && sp.normStart < matchEnd {
			if firstIdx < 0 {
				firstIdx = i
			}
			lastIdx = i
		}
	}
	if firstIdx < 0 {
		return "", 0, 0, false
	}

	winStart := firstIdx - windowWords
	if winStart < 0 {
		winStart = 0
	}
	winEnd := lastIdx + windowWords
	if winEnd >= len(spans) {
		winEnd = len(spans) - 1
	}

	words := make([]string, 0, winEnd-winStart+1)
	for i := winStart; i <= winEnd; i++ {
		words = append(words, spans[i].text)
	}

	return strings.Join(words, " "), firstIdx - winStart, winEnd - lastIdx, true
}

func findBestMatch(haystack, needle string, spans []wordSpan, origAnchor int) int {
	bestPos := -1
	bestDist := int(^uint(0) >> 1) // MaxInt

	searchFrom := 0
	for {
		rel := strings.Index(haystack[searchFrom:], needle)
		if rel < 0 {
			break
		}
		pos := searchFrom + rel
		if origAnchor < 0 {
			return pos
		}

		origPos := normToOrigOffset(spans, pos)
		dist := origPos - origAnchor
		if dist < 0 {
			dist = -dist
		}
		if dist < bestDist {
			bestDist = dist
			bestPos = pos
		}

		searchFrom = pos + 1
		if searchFrom >= len(haystack) {
			break
		}
	}
	return bestPos
}

func normToOrigOffset(spans []wordSpan, normPos int) int {
	lo, hi := 0, len(spans)-1
	for lo <= hi {
		mid := (lo + hi) / 2
		if normPos < spans[mid].normStart {
			hi = mid - 1
		} else if normPos >= spans[mid].normEnd {
			lo = mid + 1
		} else {
			return spans[mid].origStart + (normPos - spans[mid].normStart)
		}
	}
	if lo < len(spans) {
		return spans[lo].origStart
	}
	return spans[len(spans)-1].origEnd
}

func sliceAroundOffset(plainText string, origAnchor, windowWords int) string {
	spans, _ := tokenizeWords(plainText)
	if len(spans) == 0 {
		return ""
	}
	center := len(spans) - 1
	for i, sp := range spans {
		if sp.origEnd >= origAnchor {
			center = i
			break
		}
	}
	winStart := center - windowWords
	if winStart < 0 {
		winStart = 0
	}
	winEnd := center + windowWords
	if winEnd >= len(spans) {
		winEnd = len(spans) - 1
	}
	words := make([]string, 0, winEnd-winStart+1)
	for i := winStart; i <= winEnd; i++ {
		words = append(words, spans[i].text)
	}
	return strings.Join(words, " ")
}
