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
@Table(name = "reading_list_items")
@Getter
@Setter
@NoArgsConstructor
public class ReadingListItemEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "reading_list_id", nullable = false)
    private Long readingListId;

    @Column(name = "chapter_id", nullable = false)
    private Long chapterId;

    @Column(name = "sort_order", nullable = false)
    private int sortOrder = 0;
}
