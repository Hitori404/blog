package com.example.blog.contribution.service;

import com.example.blog.article.dto.ArticleUpdateDTO;
import com.example.blog.contribution.dto.BatchDeleteSubmissionDTO;
import com.example.blog.contribution.dto.BatchPublishDTO;
import com.example.blog.contribution.dto.PublishDTO;
import com.example.blog.contribution.dto.ReturnDTO;
import com.example.blog.contribution.dto.SubmissionCreateDTO;
import com.example.blog.contribution.dto.SubmissionSubmitDTO;
import com.example.blog.contribution.vo.BylineVO;
import com.example.blog.contribution.vo.SubmissionVO;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;

import java.util.List;
import java.util.Map;

/** 作者投稿与管理员审核。作者名取自登录身份，写操作拒绝过期版本。 */
public interface SubmissionService {
    /** 保存独立草稿，传入相同请求键和相同内容时返回已有稿件。 */
    SubmissionVO create(String username, SubmissionCreateDTO dto, String requestKey);

    /** 按认证账号查询自己的稿件，跨作者访问与稿件不存在均返回 404。 */
    SubmissionVO getOwn(String username, long id);

    /** 从第 1 页起查询本人稿件，每页最多 30 篇。 */
    List<SubmissionVO> listOwn(String username, int page);

    /** 保存草稿或退回稿，待审和已发布原稿只读。 */
    SubmissionVO update(String username, long id, ArticleUpdateDTO dto);

    /** 非空稿件按版本送审，授权账号可指定分类建议，送审后禁止修改原稿。 */
    SubmissionVO submit(String username, long id, SubmissionSubmitDTO dto);

    /** 管理员从第 1 页起查询待审核稿件，每页最多 30 篇。 */
    List<SubmissionVO> listPending(int page);

    /** 管理员预览当前待审稿，已处理时返回 404。 */
    SubmissionVO getPending(long id);

    /** 返回待审核总数，供后台入口提示。 */
    long countPending();

    /** 退回指定版本并向作者显示意见，状态冲突时返回 409。 */
    SubmissionVO returnForChanges(long id, ReturnDTO dto);

    /** 审核通过时原子创建并发布正式文章，任何一步失败均保留待审状态。 */
    SubmissionVO publish(long id, PublishDTO dto);

    /** 按请求顺序发布 1 至 30 份待审稿，版本、状态或分类失效时抛出业务异常并回滚整批。 */
    void publishBatch(@NotNull @Valid BatchPublishDTO dto);

    /** 永久删除 1 至 30 份指定版本的待审原稿，状态或版本冲突时抛出业务异常并回滚整批。 */
    void deletePendingBatch(@NotNull @Valid BatchDeleteSubmissionDTO dto);

    /** 按调用方已核验阅读权限的文章标识批量读取投稿署名，无投稿关联的原有文章不变。 */
    Map<Long, BylineVO> bylines(List<Long> articleIds);
}
