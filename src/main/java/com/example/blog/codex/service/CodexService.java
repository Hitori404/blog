package com.example.blog.codex.service;

import com.example.blog.codex.dto.CodexChatDTO;
import com.example.blog.common.exception.BusinessException;

import java.util.List;

/** 使用本机 Codex 生成写作建议。每次只提交指定素材，不变更文章。 */
public interface CodexService {

    /**
     * 根据已校验的问题、当前稿件和最近问答返回一条 Markdown 回复。可联网核实资料，不保存对话。
     * @throws BusinessException 服务忙、执行失败或回复无效
     */
    String chat(CodexChatDTO request);

    /**
     * 根据 1 至 32000 个字符的非空正文生成三个不同的标题，每个最多 200 个字符。
     * @throws BusinessException 输入不合规、服务忙、执行失败或输出不合规
     */
    List<String> generateTitles(String content);

    /**
     * 根据 1 至 32000 个字符的非空正文生成至多 500 个字符的摘要。
     * @throws BusinessException 输入不合规、服务忙、执行失败或输出不合规
     */
    String generateSummary(String content);

    /**
     * 润色并排版 1 至 32000 个字符的非空正文或选区，保留返回的 Markdown 空白。
     * @throws BusinessException 输入不合规、服务忙、执行失败或输出不合规
     */
    String polishContent(String content);
}
