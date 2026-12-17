package com.wfp.catalog.product;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.wfp.catalog.common.error.ApiException;
import com.wfp.catalog.product.dto.CreateProductRequest;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Business rules without Spring: GTIN check digit, sort whitelist, LIKE escaping, trimming. */
class ProductUnitTest {

    @Test
    void gtinAcceptsValidCheckDigitsForAllFourLengths() {
        for (String valid : List.of("96385074", "036000291452", "4006381333931", "10012345678902")) {
            assertThat(GtinValidator.isValidGtin(valid)).as(valid).isTrue();
        }
    }

    @Test
    void gtinRejectsWrongCheckDigitLengthAndNonDigits() {
        for (String invalid : List.of("96385075", "4006381333932", "400638133393", "4006381333A31", "", "123456789",
                "123456789012345")) {
            assertThat(GtinValidator.isValidGtin(invalid)).as(invalid).isFalse();
        }
        assertThat(new GtinValidator().isValid(null, null)).isTrue();
    }

    @Test
    void sortDefaultsToCreatedAtDescAndParsesDirections() {
        assertThat(ProductSort.parse(null)).isEqualTo(ProductSort.DEFAULT);
        assertThat(ProductSort.parse(List.of())).isEqualTo(ProductSort.DEFAULT);
        assertThat(ProductSort.parse(List.of("sku", "name, DESC")).orders()).containsExactly(
                new ProductSort.Order("sku", true), new ProductSort.Order("name", false));
    }

    @Test
    void sortRejectsFieldsOutsideTheWhitelist() {
        for (String bad : List.of("id", "weightGrams", "sku,up", "sku,asc,desc", "", ",asc")) {
            assertThatThrownBy(() -> ProductSort.parse(List.of(bad))).as(bad).isInstanceOf(ApiException.class)
                    .extracting(e -> ((ApiException) e).code()).isEqualTo("VALIDATION_FAILED");
        }
    }

    @Test
    void likeEscapingMakesWildcardsLiteral() {
        assertThat(ProductQueryRepository.escapeLike("50%_off\\")).isEqualTo("50\\%\\_off\\\\");
    }

    @Test
    void requestTrimsSkuAndName() {
        var request = new CreateProductRequest("  ABC-1 ", " Mug  ", null, 1, 1, 1, 1, TrackingMode.QUANTITY, null, null);
        assertThat(request.sku()).isEqualTo("ABC-1");
        assertThat(request.name()).isEqualTo("Mug");
    }
}
