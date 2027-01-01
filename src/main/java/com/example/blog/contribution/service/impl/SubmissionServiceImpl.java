package com.example.blog.contribution.service.impl;

import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.example.blog.article.dto.ArticleUpdateDTO;
import com.example.blog.article.service.ArticleService;
import com.example.blog.article.service.CategoryService;
import com.example.blog.article.vo.ArticleVO;
import com.example.blog.common.exception.BusinessException;
import com.example.blog.common.exception.CommonErrorCode;
import com.example.blog.contribution.convert.SubmissionConverter;
import com.example.blog.contribution.dto.BatchDeleteSubmissionDTO;
import com.example.blog.contribution.dto.BatchPublishDTO;
import com.example.blog.contribution.dto.PublishDTO;
import com.example.blog.contribution.dto.ReturnDTO;
import com.example.blog.contribution.dto.SubmissionCreateDTO;
import com.example.blog.contribution.dto.SubmissionSubmitDTO;
import com.example.blog.contribution.entity.Submission;
import com.example.blog.contribution.enums.ContributionErrorCode;
import com.example.blog.contribution.enums.SubmissionStatus;
import com.example.blog.contribution.mapper.SubmissionMapper;
import com.example.blog.contribution.service.AuthorCategoryService;
import com.example.blog.contribution.service.SubmissionService;
import com.example.blog.contribution.vo.BylineVO;
import com.example.blog.contribution.vo.SubmissionVO;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.validation.annotation.Validated;

import java.time.LocalDateTime;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.stream.Collectors;

/** 按作者和版本隔离投稿。只有审核通过的稿件会进入原有文章库和发布缓存。 */
@Slf4j
@Service
@Validated
@RequiredArgsConstructor
public class SubmissionServiceImpl implements SubmissionService {
    private final SubmissionMapper submissions;
    private final SubmissionConverter converter;
    private final ArticleService articles;
    private final AuthorCategoryService categories;
    private final CategoryService articleCategories;

    /** {@inheritDoc} */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public SubmissionVO create(String username, SubmissionCreateDTO dto, String requestKey) {
        if (requestKey != null && !requestKey.matches("[a-zA-Z0-9._-]{1,80}")) {
            throw new BusinessException(CommonErrorCode.INVALID);
        }
        Submission draft = converter.toEntity(dto);
        draft.setUsername(username);
        draft.setVersion(1L);
        draft.setStatus(SubmissionStatus.DRAFT);
        draft.setUpdatedAt(LocalDateTime.now());
        draft.setRequestKey(requestKey);
        if (submissions.insertOnce(draft) == 0) {
            Submission existing = submissions.selectOne(Wrappers.<Submission>lambdaQuery()
                    .eq(Submission::getUsername, username).eq(Submission::getRequestKey, requestKey));
            if (existing == null || !existing.getTitle().equals(dto.title())
                    || !existing.getSummary().equals(dto.summary()) || !existing.getContent().equals(dto.content())) {
                throw new BusinessException(ContributionErrorCode.REUSED_KEY);
            }
            return getOwn(username, existing.getId());
        }
        log.info("已保存新投稿，submissionId={}", draft.getId());
        return getOwn(username, draft.getId());
    }

    /** {@inheritDoc} */
    @Override
    public SubmissionVO getOwn(String username, long id) {
        return require(submissions.getOwn(username, id));
    }

    /** {@inheritDoc} */
    @Override
    public List<SubmissionVO> listOwn(String username, int page) {
        return submissions.listOwn(username, offset(page));
    }

    /** {@inheritDoc} */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public SubmissionVO update(String username, long id, ArticleUpdateDTO dto) {
        SubmissionVO current = getOwn(username, id);
        Submission changes = new Submission();
        converter.update(dto, changes);
        saveAuthorChanges(current, dto.version(), changes);
        return getOwn(username, id);
    }

    /** {@inheritDoc} */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public SubmissionVO submit(String username, long id, SubmissionSubmitDTO dto) {
        SubmissionVO current = getOwn(username, id);
        if (current.content().isBlank()) {
            throw new BusinessException(ContributionErrorCode.EMPTY);
        }
        Submission changes = new Submission();
        changes.setStatus(SubmissionStatus.PENDING);
        if (dto.categoryName() != null) {
            changes.setSuggestedCategoryId(categories.resolveCategory(username, dto.categoryName()));
        }
        saveAuthorChanges(current, dto.version(), changes);
        log.info("稿件已送审，submissionId={}", id);
        return getOwn(username, id);
    }

    /** 保存退回稿时保留意见，只有再次送审时才清除。版本条件防止校验后内容被换掉。 */
    private void saveAuthorChanges(SubmissionVO current, long version, Submission changes) {
        if (!current.editable() || current.version() != version) {
            throw new BusinessException(ContributionErrorCode.CONFLICT);
        }
        LambdaUpdateWrapper<Submission> condition = advance(current.id(), version)
                .eq(Submission::getUsername, current.username()).eq(Submission::getStatus, current.status())
                .set(changes.getStatus() == SubmissionStatus.PENDING, Submission::getReason, null)
                .set(changes.getStatus() == SubmissionStatus.PENDING && changes.getSuggestedCategoryId() == null,
                        Submission::getSuggestedCategoryId, null);
        checkUpdated(submissions.update(changes, condition));
    }

    /** {@inheritDoc} */
    @Override
    public List<SubmissionVO> listPending(int page) {
        return submissions.listPending(offset(page));
    }

    /** {@inheritDoc} */
    @Override
    public SubmissionVO getPending(long id) {
        return require(submissions.getPending(id));
    }

    /** {@inheritDoc} */
    @Override
    public long countPending() {
        return submissions.selectCount(Wrappers.<Submission>lambdaQuery()
                .eq(Submission::getStatus, SubmissionStatus.PENDING));
    }

    /** {@inheritDoc} */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public SubmissionVO returnForChanges(long id, ReturnDTO dto) {
        Submission pending = lockReview(id, dto.version());
        checkUpdated(submissions.update(advance(id, dto.version())
                .set(Submission::getStatus, SubmissionStatus.RETURNED)
                .set(Submission::getReason, dto.reason().strip())));
        log.info("稿件已退回，submissionId={}", id);
        return getOwn(pending.getUsername(), id);
    }

    /** {@inheritDoc} */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public SubmissionVO publish(long id, PublishDTO dto) {
        Submission pending = lockReview(id, dto.version());
        publishLocked(pending, dto.categoryId(), dto.privateArticle());
        return getOwn(pending.getUsername(), id);
    }

    /** {@inheritDoc} */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public void publishBatch(BatchPublishDTO dto) {
        List<BatchPublishDTO.Item> items = dto.items();
        checkUnique(items.stream().map(BatchPublishDTO.Item::id).toList());
        Map<Long, Submission> locked = submissions.lockPendingBatch(items);
        if (locked.size() != items.size()) {
            throw new BusinessException(ContributionErrorCode.CONFLICT);
        }
        // 与单篇审核一样先锁稿件后锁分类。各批次按相同顺序锁定目标分类，再按管理员看到的顺序发布。
        items.stream().map(BatchPublishDTO.Item::categoryId).filter(Objects::nonNull)
                .distinct().sorted().forEachOrdered(articleCategories::lockCategory);
        for (BatchPublishDTO.Item item : items) {
            publishLocked(locked.get(item.id()), item.categoryId(), item.privateArticle());
        }
    }

    /** 仅在持有待审稿行锁且已核验版本后调用，阅读范围、发布快照和原稿归属一起提交。 */
    private void publishLocked(Submission pending, Long categoryId, Boolean privateArticle) {
        ArticleVO draft = articles.createArticle(converter.toArticle(pending, categoryId, privateArticle));
        articles.publishArticle(draft.id(), draft.version());
        checkUpdated(submissions.update(advance(pending.getId(), pending.getVersion())
                .set(Submission::getStatus, SubmissionStatus.PUBLISHED)
                .set(Submission::getArticleId, draft.id())));
        log.info("审核通过并发布，submissionId={}，articleId={}", pending.getId(), draft.id());
    }

    /** {@inheritDoc} */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public void deletePendingBatch(BatchDeleteSubmissionDTO dto) {
        List<BatchDeleteSubmissionDTO.Item> items = dto.items();
        checkUnique(items.stream().map(BatchDeleteSubmissionDTO.Item::id).toList());
        if (submissions.deletePendingBatch(items) != items.size()) {
            throw new BusinessException(ContributionErrorCode.CONFLICT);
        }
        log.info("已删除待审原稿，数量={}", items.size());
    }

    private void checkUnique(List<Long> ids) {
        if (new HashSet<>(ids).size() != ids.size()) {
            throw new BusinessException(CommonErrorCode.INVALID);
        }
    }

    /** 等待其他审核事务完成后复核状态和版本，阻止旧窗口批准退回后重投的稿件。 */
    private Submission lockReview(long id, long version) {
        Submission pending = submissions.lockPending(id);
        if (pending == null || pending.getVersion() != version) {
            throw new BusinessException(ContributionErrorCode.CONFLICT);
        }
        return pending;
    }

    /** {@inheritDoc} */
    @Override
    public Map<Long, BylineVO> bylines(List<Long> articleIds) {
        if (articleIds.isEmpty()) {
            return Map.of();
        }
        return submissions.listBylines(articleIds).stream()
                .collect(Collectors.toMap(BylineVO::articleId, Function.identity()));
    }

    private LambdaUpdateWrapper<Submission> advance(long id, long version) {
        return Wrappers.<Submission>lambdaUpdate().eq(Submission::getId, id).eq(Submission::getVersion, version)
                .set(Submission::getVersion, version + 1).set(Submission::getUpdatedAt, LocalDateTime.now());
    }

    private void checkUpdated(int count) {
        if (count != 1) {
            throw new BusinessException(ContributionErrorCode.CONFLICT);
        }
    }

    private SubmissionVO require(SubmissionVO submission) {
        if (submission == null) {
            throw new BusinessException(ContributionErrorCode.MISSING);
        }
        return submission;
    }

    private long offset(int page) {
        if (page < 1) {
            throw new BusinessException(CommonErrorCode.INVALID);
        }
        return (page - 1L) * 30;
    }
}
