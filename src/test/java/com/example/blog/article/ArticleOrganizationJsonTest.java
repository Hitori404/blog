package com.example.blog.article;

import com.example.blog.article.dto.ArticleCreateDTO;
import com.example.blog.article.dto.ArticleMoveDTO;
import com.example.blog.article.dto.ArticleStarDTO;
import com.example.blog.article.dto.CategoryCreateDTO;
import com.example.blog.article.dto.CategoryUpdateDTO;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** 验证后台整理字段在 Bean 校验前保留 JSON 类型，不会将错误输入转换为有效操作。 */
class ArticleOrganizationJsonTest {
    private final ObjectMapper json = new ObjectMapper();

    @Test
    @DisplayName("移动允许显式清空分类，不能将字符串或小数解释为有效标识")
    void validateMoveIds() throws JsonProcessingException {
        String move = """
                {"articles":[{"id":%s,"categoryId":%s}],"targetId":%s}
                """;
        ArticleMoveDTO request = json.readValue(move.formatted(1, 2, "null"), ArticleMoveDTO.class);
        assertThat(request.targetId()).isNull();
        assertThat(request.articles()).containsExactly(new ArticleMoveDTO.Source(1L, 2L));

        for (String invalid : List.of("1.9", "\"\"", "\"null\"", "\"1\"")) {
            reject(move.formatted(1, 2, invalid), ArticleMoveDTO.class);
        }
        reject(move.formatted("1.9", 2, 3), ArticleMoveDTO.class);
        reject(move.formatted(1, "\"\"", 3), ArticleMoveDTO.class);
    }

    @Test
    @DisplayName("创建和修改的分类标识及分类版本拒绝类型转换，旧草稿请求仍可省略分类")
    void validateCategoryIdsAndVersion() throws JsonProcessingException {
        assertThat(json.readValue("{\"title\":\"草稿\"}", ArticleCreateDTO.class).categoryId()).isNull();
        reject("{\"title\":\"草稿\",\"categoryId\":1.9}", ArticleCreateDTO.class);
        reject("{\"name\":\"分类\",\"parentId\":\"\"}", CategoryCreateDTO.class);
        reject("{\"name\":\"分类\",\"parentId\":\"null\",\"version\":1}", CategoryUpdateDTO.class);
        reject("{\"name\":\"分类\",\"parentId\":null,\"version\":1.9}", CategoryUpdateDTO.class);
    }

    @Test
    @DisplayName("星标接受布尔值，拒绝数字和字符串")
    void validateStar() throws JsonProcessingException {
        assertThat(json.readValue("{\"starred\":true}", ArticleStarDTO.class).starred()).isTrue();
        assertThat(json.readValue("{\"starred\":false}", ArticleStarDTO.class).starred()).isFalse();
        reject("{\"starred\":-5}", ArticleStarDTO.class);
        reject("{\"starred\":\"true\"}", ArticleStarDTO.class);
    }

    private void reject(String body, Class<?> type) {
        assertThatThrownBy(() -> json.readValue(body, type)).isInstanceOf(JsonProcessingException.class);
    }
}
