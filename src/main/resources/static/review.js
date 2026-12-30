import {prepareCodeBlocks} from './highlight.js';

// 仅处理审核正文，原文折叠区保留可供核对的 Markdown。
prepareCodeBlocks(document.querySelector('.manuscript .prose'), {preview: true});

// 后台分类选项由 admin.js 按路径重建。无建议的旧稿默认归到顶层 codex。
const review = document.querySelector('#review');
if (review.dataset.author === 'codex') {
    const root = [...categories].find(([, item]) => !item.parent && item.name === 'codex')?.[0];
    const suggested = review.dataset.category;
    if (root) {
        const selected = categories.get(suggested)?.parent === root ? suggested : root;
        categoryPicker.value = selected;
        const note = document.querySelector('#category-note');
        note.textContent = (selected === root ? '默认分类' : '投稿建议') + ' · ' + categoryLabel(selected);
        note.hidden = false;
    }
}
