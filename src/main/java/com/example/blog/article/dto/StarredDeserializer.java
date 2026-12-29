package com.example.blog.article.dto;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.DeserializationContext;
import com.fasterxml.jackson.databind.JsonDeserializer;

import java.io.IOException;

/** 星标只接受 JSON 布尔值，避免数字或字符串被解释为添加或取消星标。 */
final class StarredDeserializer extends JsonDeserializer<Boolean> {
    /** 直接读取布尔令牌，类型错误时抛出解析异常，显式 null 由必填约束处理。 */
    @Override
    public Boolean deserialize(JsonParser parser, DeserializationContext context) throws IOException {
        return parser.getBooleanValue();
    }
}
