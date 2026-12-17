package com.superagent.agent.memory;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class MemorySectionsTest {

    @Test
    void categoriesKeepTheirNameWithTheOldHeadingsKeepingTheirMeaning() {
        assertThat(MemorySections.category("关于用户")).isEqualTo("用户偏好");
        assertThat(MemorySections.category("目标与项目")).isEqualTo("项目理解");
        assertThat(MemorySections.category("决定与约定")).isEqualTo("工作约定");
        assertThat(MemorySections.category("  ## 自定义类别  ")).isEqualTo("自定义类别");
        assertThat(MemorySections.category("踩过的坑\n第二行")).isEqualTo("踩过的坑 第二行");
        assertThat(MemorySections.category(" ")).isEqualTo(MemorySections.OTHER);
        assertThat(MemorySections.category(null)).isEqualTo(MemorySections.OTHER);
    }
}
