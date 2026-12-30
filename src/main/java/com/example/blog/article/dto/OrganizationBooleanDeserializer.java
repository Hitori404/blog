package com.example.blog.article.dto;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.DeserializationContext;
import com.fasterxml.jackson.databind.JsonDeserializer;

import java.io.IOException;

/** 星标和分类公开开关只接受 JSON 布尔值，禁止从数字或字符串隐式转换。 */
public final class OrganizationBooleanDeserializer extends JsonDeserializer<Boolean> {
    /** 直接读取布尔令牌，类型错误时抛出解析异常，显式 null 由必填约束处理。 */
    @Override
    public Boolean deserialize(JsonParser parser, DeserializationContext context) throws IOException {
        return parser.getBooleanValue();
    }
}
