package com.resalemarket.user;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class UserAdminRepositoryTest {

    @Test
    void likeWildcardsInTheSearchTextMeanThemselves() {
        assertThat(UserAdminRepository.escapeLike("50%_off")).isEqualTo("50\\%\\_off");
        assertThat(UserAdminRepository.escapeLike("a\\b")).isEqualTo("a\\\\b");
        assertThat(UserAdminRepository.escapeLike("plain")).isEqualTo("plain");
    }
}
