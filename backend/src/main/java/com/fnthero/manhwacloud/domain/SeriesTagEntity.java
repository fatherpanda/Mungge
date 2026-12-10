package com.fnthero.manhwacloud.domain;

import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Entity
@Table(name = "series_tags")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
public class SeriesTagEntity {

    @EmbeddedId
    private SeriesTagId id;
}
