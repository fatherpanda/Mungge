package com.fnthero.manhwacloud.metadata;

import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;

/**
 * Parses Korean, Japanese, and English manga/comic filenames into normalized
 * series title, volume number, chapter number, and optional author metadata.
 */
@Component
public class FilenameSeriesParser {

    private static final Pattern LEADING_BRACKET_AUTHOR = Pattern.compile("^\\s*\\[([^\\]]+)]\\s*");
    private static final Pattern TRAILING_METADATA_BRACKETS = Pattern.compile("\\s*(?:\\[[^\\]]*]|\\([^)]*\\))\\s*$");

    // Volume patterns: 01권, 제1권, Vol.02, Vol 2, v02, 第01巻, 01巻
    private static final Pattern VOLUME_PATTERN = Pattern.compile(
            "(?iu)(?:^|[\\s._\\-])(?:(?:제\\s*)?(\\d+(?:\\.\\d+)?)\\s*권|(?:vol\\.?|volume|v)\\s*0*(\\d+(?:\\.\\d+)?)|(?:第\\s*)?(\\d+(?:\\.\\d+)?)\\s*巻)(?=$|[\\s._\\-])"
    );

    // Chapter patterns: 003화, 제12화, Ch.12, Chapter 12, c12, #05, 第12話, 12話
    private static final Pattern CHAPTER_PATTERN = Pattern.compile(
            "(?iu)(?:^|[\\s._\\-])(?:(?:제\\s*)?(\\d+(?:\\.\\d+)?)\\s*화|(?:ch\\.?|chapter|ep\\.?|c|#)\\s*0*(\\d+(?:\\.\\d+)?)|(?:第\\s*)?(\\d+(?:\\.\\d+)?)\\s*話)(?=$|[\\s._\\-])"
    );

    // Trailing standalone number (e.g. "원피스 105", "Berserk 041")
    private static final Pattern TRAILING_NUMBER_PATTERN = Pattern.compile(
            "(?u)^(.+?)[\\s._\\-]+0*(\\d+(?:\\.\\d+)?)\\s*$"
    );

    public ParsedFilename parse(String rawFilename) {
        if (rawFilename == null || rawFilename.isBlank()) {
            throw new IllegalArgumentException("Filename must not be blank");
        }

        String baseName = stripExtension(extractFilenameOnly(rawFilename)).trim();
        String author = null;

        Matcher authorMatcher = LEADING_BRACKET_AUTHOR.matcher(baseName);
        if (authorMatcher.find()) {
            author = authorMatcher.group(1).trim();
            baseName = baseName.substring(authorMatcher.end()).trim();
        }

        // Remove trailing tags such as (Digital), [완결], [Scan]
        String cleaned = stripTrailingBrackets(baseName);
        String trailingNotes = baseName.substring(cleaned.length());

        Double volume = null;
        Double chapter = null;
        String chapterSubtitle = null;

        Matcher volMatcher = VOLUME_PATTERN.matcher(cleaned);
        if (volMatcher.find()) {
            volume = parseFirstMatchedGroup(volMatcher, 1, 2, 3);
            cleaned = (cleaned.substring(0, volMatcher.start()) + " " + cleaned.substring(volMatcher.end())).trim();
        }

        Matcher chMatcher = CHAPTER_PATTERN.matcher(cleaned);
        if (chMatcher.find()) {
            chapter = parseFirstMatchedGroup(chMatcher, 1, 2, 3);
            String suffix = (cleaned.substring(chMatcher.end()) + trailingNotes)
                    .replaceFirst("^[\\s._–—-]+", "").strip();
            if (!suffix.isEmpty()) {
                chapterSubtitle = suffix;
            }
            cleaned = (cleaned.substring(0, chMatcher.start()) + " " + cleaned.substring(chMatcher.end())).trim();
        }

        if (volume == null && chapter == null) {
            Matcher trailingNum = TRAILING_NUMBER_PATTERN.matcher(cleaned);
            if (trailingNum.matches()) {
                cleaned = trailingNum.group(1).trim();
                volume = Double.parseDouble(trailingNum.group(2));
            }
        }

        String normalizedTitle = normalizeTitle(cleaned);
        if (normalizedTitle.isEmpty()) {
            normalizedTitle = normalizeTitle(baseName);
        }

        boolean oneShot = (volume == null && chapter == null);
        return new ParsedFilename(normalizedTitle, volume, chapter, chapterSubtitle, author, oneShot);
    }

    private static String extractFilenameOnly(String rawPath) {
        String normalized = rawPath.replace('\\', '/');
        int slashIdx = normalized.lastIndexOf('/');
        return slashIdx >= 0 ? normalized.substring(slashIdx + 1) : normalized;
    }

    private static String stripExtension(String filename) {
        int dotIdx = filename.lastIndexOf('.');
        if (dotIdx > 0) {
            String ext = filename.substring(dotIdx + 1);
            if (ext.matches("(?i)cbz|cbr|cb7|zip|rar|7z|pdf|epub")) {
                return filename.substring(0, dotIdx);
            }
        }
        return filename;
    }

    private static String stripTrailingBrackets(String input) {
        String current = input;
        while (true) {
            Matcher m = TRAILING_METADATA_BRACKETS.matcher(current);
            if (m.find() && m.start() > 0) {
                current = current.substring(0, m.start()).trim();
            } else {
                break;
            }
        }
        return current;
    }

    private static Double parseFirstMatchedGroup(Matcher matcher, int... groups) {
        for (int g : groups) {
            String val = matcher.group(g);
            if (val != null && !val.isBlank()) {
                return Double.parseDouble(val);
            }
        }
        return null;
    }

    private static String normalizeTitle(String raw) {
        String replaced = raw.replace('_', ' ');
        // Collapse repeated separators/spaces and trim leading/trailing punctuation
        replaced = replaced.replaceAll("\\s+", " ").trim();
        replaced = replaced.replaceAll("^[\\-._]+|[\\-._]+$", "").trim();
        return replaced;
    }
}
