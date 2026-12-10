package com.fnthero.manhwacloud.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Entity
@Table(name = "chapter_pages")
@Getter
@Setter
@NoArgsConstructor
public class ChapterPageEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "chapter_id", nullable = false)
    private Long chapterId;

    @Column(name = "page_number", nullable = false)
    private int pageNumber;

    @Column(name = "entry_name", nullable = false)
    private String entryName;

    @Column(nullable = false)
    private int width = 0;

    @Column(nullable = false)
    private int height = 0;

    @Column(name = "is_double_spread", nullable = false)
    private boolean doubleSpread = false;

    @Column(name = "thumbnail_generated", nullable = false)
    private boolean thumbnailGenerated;
}
