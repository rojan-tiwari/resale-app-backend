package com.resalemarket.category;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Set;
import org.junit.jupiter.api.Test;

class CategorySlugsTest {

    @Test
    void aNameBecomesLowerCaseWordsJoinedByHyphens() {
        assertThat(CategorySlugs.slugify("Mobiles & Tablets")).isEqualTo("mobiles-tablets");
        assertThat(CategorySlugs.slugify("  Toys, Games & Hobbies!  ")).isEqualTo("toys-games-hobbies");
        assertThat(CategorySlugs.slugify("Wi-Fi routers (2.4/5 GHz)")).isEqualTo("wi-fi-routers-2-4-5-ghz");
    }

    @Test
    void accentsAreFoldedAway() {
        assertThat(CategorySlugs.slugify("Café Équipement")).isEqualTo("cafe-equipement");
    }

    @Test
    void aNameWithoutLatinLettersFallsBackToCategory() {
        assertThat(CategorySlugs.slugify("मोबाइल")).isEqualTo("category");
        assertThat(CategorySlugs.slugify("!!!")).isEqualTo("category");
    }

    @Test
    void aVeryLongNameIsCutLeavingRoomForANumberAndNeverEndsInAHyphen() {
        String slug = CategorySlugs.slugify("word ".repeat(60));

        assertThat(slug.length()).isLessThanOrEqualTo(CategorySlugs.MAX_LENGTH - 6);
        assertThat(slug).doesNotEndWith("-").doesNotStartWith("-");
    }

    @Test
    void aTakenSlugGetsTheFirstFreeNumber() {
        Set<String> taken = Set.of("toys", "toys-2", "toys-3");

        assertThat(CategorySlugs.unique("Toys", taken::contains)).isEqualTo("toys-4");
        assertThat(CategorySlugs.unique("Games", taken::contains)).isEqualTo("games");
    }

    @Test
    void everySlugItMakesIsAcceptedByTheRequestPattern() {
        for (String name : new String[] {"Mobiles & Tablets", "मोबाइल", "Café", "A", "x".repeat(300)}) {
            assertThat(CategorySlugs.slugify(name)).matches("[a-z0-9]+(-[a-z0-9]+)*");
        }
    }
}
