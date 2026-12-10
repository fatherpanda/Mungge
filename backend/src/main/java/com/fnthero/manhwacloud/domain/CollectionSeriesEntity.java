package com.fnthero.manhwacloud.domain;

import jakarta.persistence.Column;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Entity
@Table(name = "collection_series")
@Getter
@Setter
@NoArgsConstructor
public class CollectionSeriesEntity {

    @EmbeddedId
    private CollectionSeriesId id;

    @Column(name = "sort_order", nullable = false)
    private int sortOrder = 0;
}
