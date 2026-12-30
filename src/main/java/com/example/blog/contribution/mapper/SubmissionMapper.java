package com.example.blog.contribution.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.example.blog.contribution.entity.Submission;
import com.example.blog.contribution.vo.BylineVO;
import com.example.blog.contribution.vo.SubmissionVO;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;

/** 以作者或待审状态为边界读写稿件。 */
@Mapper
public interface SubmissionMapper extends BaseMapper<Submission> {
    /** 按作者和请求键免重复创建，返回插入行数。 */
    int insertOnce(Submission submission);

    /** 在作者范围内读取一篇稿件，不存在或越权返回 null。 */
    SubmissionVO getOwn(@Param("username") String username, @Param("id") long id);

    /** 仅返回指定作者自己的摘要，按最近变更排序。 */
    List<SubmissionVO> listOwn(@Param("username") String username, @Param("offset") long offset);

    /** 待审列表按提交先后排序。 */
    List<SubmissionVO> listPending(@Param("offset") long offset);

    /** 管理员只可预览待审原文。 */
    SubmissionVO getPending(@Param("id") long id);

    /** 审核时锁定待审稿，返回 null 表示稿件已离开队列。 */
    Submission lockPending(@Param("id") long id);

    /** 分类加锁后检查是否关联非本人文章，包含已撤回稿和管理员独立创建的草稿。 */
    boolean hasOtherArticles(@Param("categoryId") long categoryId, @Param("username") String username);

    /** 按归属锁定本人已公开稿件的文章，撤回或无权访问时返回 null。 */
    Long lockPublishedArticle(@Param("username") String username, @Param("id") long id);

    /** 按文章标识批量查询公开署名，不包含任何私有字段。 */
    List<BylineVO> listBylines(@Param("ids") List<Long> ids);
}
