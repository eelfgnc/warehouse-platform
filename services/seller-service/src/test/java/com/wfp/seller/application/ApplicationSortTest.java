package com.wfp.seller.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.wfp.seller.common.error.ApiException;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** UC-SELLER-003: the sort whitelist and the LIKE escaping of {@code q}. */
class ApplicationSortTest {

    @Test
    void defaultsToNewestFirst() {
        assertThat(ApplicationSort.parse(null)).isEqualTo(ApplicationSort.DEFAULT);
        assertThat(ApplicationSort.DEFAULT.orders())
                .containsExactly(new ApplicationSort.Order("submittedAt", false));
    }

    @Test
    void parsesRepeatedValues_directionDefaultsToAscending() {
        assertThat(ApplicationSort.parse(List.of("companyName", "submittedAt,DESC")).orders()).containsExactly(
                new ApplicationSort.Order("companyName", true), new ApplicationSort.Order("submittedAt", false));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "id", "companyName,up", "submittedAt,asc,desc", "submittedAt,"})
    void rejectsEverythingElse(String value) {
        assertThatThrownBy(() -> ApplicationSort.parse(List.of(value))).isInstanceOf(ApiException.class)
                .satisfies(e -> assertThat(((ApiException) e).code()).isEqualTo("VALIDATION_FAILED"));
    }

    @Test
    void likeWildcardsAreEscaped() {
        assertThat(ApplicationQueryRepository.escapeLike("a%b_c\\d")).isEqualTo("a\\%b\\_c\\\\d");
    }
}
