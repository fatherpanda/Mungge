package com.fnthero.manhwacloud.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import java.time.Instant;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Entity
@Table(name = "reader_settings")
@Getter
@Setter
@NoArgsConstructor
public class ReaderSettingEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "scope_type", nullable = false)
    private String scopeType;

    @Column(name = "scope_id", nullable = false)
    private Long scopeId;

    @Column(name = "user_id", nullable = false)
    private Long userId = 0L;

    @Column(name = "device_key", nullable = false)
    private String deviceKey = "DEFAULT";

    @Column(name = "read_direction")
    private String readDirection;

    @Column(name = "page_size")
    private Integer pageSize;

    @Column(name = "first_page_single")
    private Boolean firstPageSingle;

    @Column(name = "page_effect")
    private String pageEffect;

    @Column(name = "webtoon_side_margin")
    private Integer webtoonSideMargin;

    @Column(name = "fit_mode")
    private String fitMode;

    @Column(name = "background_theme")
    private String backgroundTheme;

    @Column(name = "brightness")
    private Integer brightness;

    @Column(name = "contrast")
    private Integer contrast;

    @Column(name = "gutter")
    private Integer gutter;

    @Column(name = "auto_hide_ms")
    private Integer autoHideMs;

    @Column(name = "created_at", nullable = false)
    private String createdAt;

    @Column(name = "updated_at", nullable = false)
    private String updatedAt;

    @PrePersist
    void prePersist() {
        String now = Instant.now().toString();
        if (createdAt == null) {
            createdAt = now;
        }
        updatedAt = now;
    }

    @PreUpdate
    void preUpdate() {
        updatedAt = Instant.now().toString();
    }
}
