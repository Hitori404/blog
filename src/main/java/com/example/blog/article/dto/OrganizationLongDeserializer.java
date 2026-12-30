package com.example.blog.article.dto;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonToken;
import com.fasterxml.jackson.databind.DeserializationContext;
import com.fasterxml.jackson.databind.JsonDeserializer;

import java.io.IOException;

/** 仅对后台整理字段禁用小数截断、空字符串转 null 等隐式转换。 */
public final class OrganizationLongDeserializer extends JsonDeserializer<Long> {
    /** 读取 JSON 整数，类型不符或溢出时抛出解析异常。显式 null 由字段的可空约束处理。 */
    @Override
    public Long deserialize(JsonParser parser, DeserializationContext context) throws IOException {
        if (!parser.hasToken(JsonToken.VALUE_NUMBER_INT)) {
            return context.reportInputMismatch(Long.class, "标识和版本号必须为整数");
        }
        return parser.getLongValue();
    }
}
