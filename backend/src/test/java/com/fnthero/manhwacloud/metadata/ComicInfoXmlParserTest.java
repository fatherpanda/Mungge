package com.fnthero.manhwacloud.metadata;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

class ComicInfoXmlParserTest {

    private final ComicInfoXmlParser parser = new ComicInfoXmlParser();

    @Test
    void parsesStandardComicInfoXmlFields() throws Exception {
        String xml = """
                <?xml version="1.0" encoding="utf-8"?>
                <ComicInfo>
                    <Title>제1화 모험의 시작</Title>
                    <Series>원피스</Series>
                    <Number>1.5</Number>
                    <Volume>1</Volume>
                    <Writer>오다 에이치로</Writer>
                    <Penciller>오다 에이치로</Penciller>
                    <Publisher>슈에이샤</Publisher>
                    <Summary>해적왕을 꿈꾸는 소년의 이야기</Summary>
                    <Genre>Action, Adventure, Fantasy</Genre>
                    <Tags>Pirates, Shonen</Tags>
                    <AgeRating>Teen</AgeRating>
                    <Manga>YesAndRightToLeft</Manga>
                </ComicInfo>
                """;

        ComicInfoMetadata meta = parser.parse(xml.getBytes(StandardCharsets.UTF_8));
        assertThat(meta.title()).isEqualTo("제1화 모험의 시작");
        assertThat(meta.series()).isEqualTo("원피스");
        assertThat(meta.number()).isEqualTo(1.5);
        assertThat(meta.volume()).isEqualTo(1.0);
        assertThat(meta.writer()).isEqualTo("오다 에이치로");
        assertThat(meta.penciller()).isEqualTo("오다 에이치로");
        assertThat(meta.publisher()).isEqualTo("슈에이샤");
        assertThat(meta.summary()).isEqualTo("해적왕을 꿈꾸는 소년의 이야기");
        assertThat(meta.genres()).containsExactly("Action", "Adventure", "Fantasy");
        assertThat(meta.tags()).containsExactly("Pirates", "Shonen");
        assertThat(meta.ageRating()).isEqualTo("Teen");
        assertThat(meta.manga()).isTrue();
        assertThat(meta.rightToLeft()).isTrue();
    }

    @Test
    void rejectsXxeDoctypePayload() {
        String xxeXml = """
                <?xml version="1.0" encoding="UTF-8"?>
                <!DOCTYPE foo [ <!ENTITY xxe SYSTEM "file:///etc/passwd"> ]>
                <ComicInfo>
                    <Series>&xxe;</Series>
                </ComicInfo>
                """;

        assertThatThrownBy(() -> parser.parse(xxeXml.getBytes(StandardCharsets.UTF_8)))
                .isInstanceOf(IOException.class);
    }
}
