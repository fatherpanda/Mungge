package com.fnthero.manhwacloud.metadata;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class FilenameSeriesParserTest {

    private final FilenameSeriesParser parser = new FilenameSeriesParser();

    @Test
    void parsesKoreanAuthorAndVolumePattern() {
        ParsedFilename parsed = parser.parse("[이노우에 타케히코] 슬램덩크 01권.cbz");
        assertThat(parsed.author()).isEqualTo("이노우에 타케히코");
        assertThat(parsed.seriesTitle()).isEqualTo("슬램덩크");
        assertThat(parsed.volumeNumber()).isEqualTo(1.0);
        assertThat(parsed.chapterNumber()).isNull();
        assertThat(parsed.oneShot()).isFalse();
    }

    @Test
    void parsesEnglishVolumeAndChapterPattern() {
        ParsedFilename parsed = parser.parse("Series Name Vol.02 Ch.12.zip");
        assertThat(parsed.author()).isNull();
        assertThat(parsed.seriesTitle()).isEqualTo("Series Name");
        assertThat(parsed.volumeNumber()).isEqualTo(2.0);
        assertThat(parsed.chapterNumber()).isEqualTo(12.0);
        assertThat(parsed.oneShot()).isFalse();
    }

    @Test
    void parsesKoreanChapterWithDecimalAndTrailingTag() {
        ParsedFilename parsed = parser.parse("나 혼자만 레벨업 003.5화 [완결].cbz");
        assertThat(parsed.seriesTitle()).isEqualTo("나 혼자만 레벨업");
        assertThat(parsed.volumeNumber()).isNull();
        assertThat(parsed.chapterNumber()).isEqualTo(3.5);
        assertThat(parsed.oneShot()).isFalse();
    }

    @Test
    void parsesJapaneseVolumePattern() {
        ParsedFilename parsed = parser.parse("[尾田栄一郎] ワンピース 第105巻 (Digital).cb7");
        assertThat(parsed.author()).isEqualTo("尾田栄一郎");
        assertThat(parsed.seriesTitle()).isEqualTo("ワンピース");
        assertThat(parsed.volumeNumber()).isEqualTo(105.0);
        assertThat(parsed.chapterNumber()).isNull();
        assertThat(parsed.oneShot()).isFalse();
    }

    @Test
    void parsesOneShotFilenameWithoutNumbers() {
        ParsedFilename parsed = parser.parse("단편작.cbz");
        assertThat(parsed.seriesTitle()).isEqualTo("단편작");
        assertThat(parsed.volumeNumber()).isNull();
        assertThat(parsed.chapterNumber()).isNull();
        assertThat(parsed.oneShot()).isTrue();
    }
}
