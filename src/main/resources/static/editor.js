import {createRecovery} from './recovery.js';
import {showVersions} from './versions.js';
import {prepareCodeBlocks} from './highlight.js';
import {applyReply, setupChat, showMarkdown} from './assistant.js';

const select = selector => document.querySelector(selector);
const fields = ['title', 'summary', 'content'].map(id => select('#' + id));
const [titleField, summary, content] = fields;
const sheet = select('.sheet');
const state = select('#state');
const save = select('#save');
const publish = select('#publish');
const preview = select('#preview');
const panes = select('.panes');
const live = select('#live');
const privacy = select('#private-article');
const privacyHint = select('#privacy-hint');
const addCategory = select('#add-category');
const aiButtons = [...document.querySelectorAll('[data-ai]')];
const selectionButton = select('[data-ai=selection]');
const revisions = select('#revisions');
const recovery = createRecovery();
let id = sheet.dataset.id;
let version = Number(sheet.dataset.version);
let dirty = false;
let saving = false;
let composing = false;
let autoTimer;
let autoPaused = false;
let edits = 0;
let firstEdit = 0;
let generating = false;
let refreshChat;
let previewTimer;
let revision = 0;

// 编辑器沿用站点主题。其他标签页切换主题时，同时更新已经打开的分栏或预览。
window.addEventListener('storage', event => {
    if (event.key === 'theme') {
        document.documentElement.dataset.theme = event.newValue === 'dark' ? 'dark' : 'light';
    }
});

function displayCategory(key) {
    // 其他窗口新建分类并移动文章后，本页可能还没有对应选项。保留服务端归属，避免误显示为未分类。
    if (key && !categories.has(key) && ![...categoryPicker.options].some(option => option.value === key)) {
        const missing = new Option('分类已变化，请刷新', key);
        missing.disabled = true;
        categoryPicker.add(missing);
    }
    categoryPicker.value = key;
}
const requestedCategory = new URLSearchParams(location.search).get('category');
if (id) displayCategory(sheet.dataset.category || '');
else if (categories.has(requestedCategory)) categoryPicker.value = requestedCategory;

function lockSaving(locked) {
    saving = locked;
    save.disabled = publish.disabled = privacy.disabled = categoryPicker.disabled = addCategory.disabled = locked;
}

function displayPrivacy(isPrivate, hidden, legacyPublic = false) {
    privacy.checked = isPrivate;
    sheet.dataset.categoryHidden = String(hidden);
    if (legacyPublic) privacyHint.textContent = '分类未公开，旧快照仍向所有访客公开。更新发布、设为私密或更改归属后不再保留例外。';
    else if (hidden) privacyHint.textContent = '分类未公开，仅管理员和原投稿作者可读。移出后仍为私密。';
    else if (isPrivate) privacyHint.textContent = '仅管理员和原投稿作者可读。';
    else privacyHint.textContent = live.hidden ? '发布后所有访客可读。' : '已向所有访客公开。';
    const label = isPrivate || hidden ? '私密发布' : '发布';
    publish.querySelector('span').textContent = live.hidden ? label : '更新发布';
}
displayPrivacy(privacy.defaultChecked, categoryHidden(categoryPicker.value), sheet.dataset.legacyPublic === 'true');
privacy.onchange = async () => {
    const privateArticle = privacy.checked;
    const hidden = sheet.dataset.categoryHidden === 'true';
    if (!id) {
        displayPrivacy(privateArticle, hidden);
        changed();
        return;
    }
    if (!live.hidden && !confirm(privacyNotice(privateArticle, hidden, true) + '确认更改？')) {
        privacy.checked = !privateArticle;
        return;
    }
    lockSaving(true);
    try {
        const result = await api('articles/' + id + '/privacy', {version, privateArticle}, 'PUT');
        // 可见性与正文独立保存，不能用服务器草稿覆盖本页尚未保存的编辑。
        version = result.version;
        sheet.dataset.version = version;
        displayPrivacy(result.privateArticle, result.categoryHidden, result.legacyPublic);
        backup();
        toast('文章阅读范围已更新');
    } catch (error) {
        privacy.checked = !privateArticle;
        toast(error.message);
    } finally {
        lockSaving(false);
    }
};

async function chooseCategory(category) {
    categoryPicker.value = category;
    const retain = sheet.dataset.categoryHidden === 'true' && (!id || category !== (sheet.dataset.category || ''));
    if (!id) {
        displayPrivacy(privacy.checked || retain, categoryHidden(category));
        changed();
        return;
    }
    lockSaving(true);
    try {
        await moveArticles([sheet.dataset], category);
        sheet.dataset.category = category;
        displayPrivacy(privacy.checked || retain, categoryHidden(category));
        toast(retain ? '文章已移动，并保留为私密' : '文章分类已更新');
    } catch (error) {
        displayCategory(sheet.dataset.category || '');
        toast(error.message);
    } finally {
        lockSaving(false);
    }
}

categoryPicker.onchange = () => chooseCategory(categoryPicker.value);
addCategory.onclick = () => openCategoryForm('', null, key => {
    fillPicker(categoryPicker, '未分类');
    return chooseCategory(key);
});

function refreshCount() {
    select('#count').textContent = Array.from(content.value.replace(/\s/g, '')).length + ' 字';
}

function readDraft() {
    return {title: titleField.value, summary: summary.value, content: content.value};
}

function backup() {
    if (dirty) recovery.save({...readDraft(), id, version, category: categoryPicker.value,
        privateArticle: privacy.checked, categoryHidden: sheet.dataset.categoryHidden === 'true', autoPaused});
}

// 停笔三秒后保存。持续输入时每三十秒保存一次，输入法选词和未完成的写入优先。
function scheduleSave() {
    clearTimeout(autoTimer);
    if (autoPaused || !dirty || composing || !titleField.value.trim()) return;
    const delay = Math.max(0, Math.min(3000, firstEdit + 30000 - Date.now()));
    autoTimer = setTimeout(() => {
        if (saving) autoTimer = setTimeout(scheduleSave, 500);
        else if (dirty && !composing) persist(false, true);
    }, delay);
}

function changed() {
    edits++;
    if (!firstEdit) firstEdit = Date.now();
    dirty = true;
    state.textContent = autoPaused ? '请检查修改并手动保存' : '尚未保存';
    backup();
    scheduleSave();
    refreshCount();
    schedulePreview();
    refreshChat?.();
}

fields.forEach(field => {
    field.addEventListener('input', changed);
    field.addEventListener('compositionstart', () => { composing = true; });
    field.addEventListener('compositionend', () => { composing = false; scheduleSave(); });
});
refreshCount();
window.addEventListener('pagehide', backup);
function restoreDraft(item, stale) {
    for (const field of fields) field.value = item[field.id];
    if (!id) {
        categoryPicker.value = categories.has(item.category) ? item.category : '';
        const hidden = categoryHidden(categoryPicker.value);
        const retain = item.categoryHidden === true && !hidden;
        displayPrivacy(item.privateArticle === true || retain, hidden);
    }
    autoPaused = stale;
    changed();
}
// 模块加载前浏览器可能已恢复表单，或用户已经开始输入。
if (fields.some(field => field.value !== field.defaultValue.replace(/\r\n?/g, '\n'))) changed();
else recovery.offer(id, version, readDraft(), restoreDraft);
revisions.onclick = () => showVersions(id, readDraft(), dirty);
window.addEventListener('beforeunload', event => {
    if (dirty || saving) {
        event.preventDefault();
        event.returnValue = true;
    }
});
document.addEventListener('keydown', event => {
    if ((event.ctrlKey || event.metaKey) && event.key.toLowerCase() === 's') {
        event.preventDefault();
        save.click();
    }
});

function showSaved(article, submitted) {
    id = String(article.id);
    sheet.dataset.id = id;
    sheet.dataset.version = article.version;
    sheet.dataset.category = String(article.categoryId || '');
    displayCategory(sheet.dataset.category);
    select('#category-hint').hidden = false;
    revisions.hidden = false;
    version = article.version;
    history.replaceState(null, '', '/admin/editor?id=' + id);
    // 正在自动保存时编辑器仍可输入，旧请求返回后只更新版本号，绝不写回过期文本。
    dirty = edits !== submitted;
    autoPaused = false;
    if (dirty) {
        backup();
        scheduleSave();
    } else {
        titleField.value = article.title;
        recovery.clear();
    }
    live.href = '/articles/' + id;
    live.hidden = !article.published;
    displayPrivacy(article.privateArticle, article.categoryHidden, article.legacyPublic);
    if (dirty) state.textContent = '尚未保存';
    else state.textContent = article.modified ? '有未发布修改' : (article.published ? '已发布' : '草稿已保存');
}

async function persist(publishing, automatic = false) {
    if (saving) return;
    if (!titleField.value.trim()) {
        titleField.focus();
        return toast('请先填写文章标题');
    }
    if (publishing && !content.value.trim()) return toast('发布前请填写正文');
    clearTimeout(autoTimer);
    firstEdit = 0;
    const submitted = edits;
    lockSaving(true);
    if (!automatic) fields.forEach(field => field.readOnly = true);
    state.textContent = automatic ? '自动保存中…' : '正在保存…';
    try {
        if (dirty || !id) {
            const body = readDraft();
            if (id) body.version = version;
            else {
                body.categoryId = Number(categoryPicker.value) || null;
                body.privateArticle = privacy.checked;
            }
            showSaved(await api(id ? 'articles/' + id : 'articles', body, id ? 'PUT' : 'POST'), submitted);
        }
        if (publishing) showSaved(await api('articles/' + id + '/publish', {version}), submitted);
        if (automatic && !dirty) state.textContent = '草稿已自动保存';
        if (publishing) toast(privacy.checked || sheet.dataset.categoryHidden === 'true' ? '已私密发布' : '已公开发布');
        else if (!automatic) toast('已保存草稿');
    } catch (error) {
        clearTimeout(autoTimer);
        autoPaused = true;
        backup();
        state.textContent = dirty ? '未能保存，请检查后手动保存' : '发布失败';
        toast(error.message);
    } finally {
        lockSaving(false);
        fields.forEach(field => field.readOnly = false);
    }
}
save.onclick = () => dirty || !id ? persist(false) : toast('没有未保存的修改');
publish.onclick = () => persist(true);

function schedulePreview() {
    const current = ++revision;
    clearTimeout(previewTimer);
    if (panes.dataset.mode === 'edit') return;
    previewTimer = setTimeout(async () => {
        try {
            const html = await api('preview', {content: content.value});
            if (current !== revision) return;
            preview.innerHTML = html;
            prepareCodeBlocks(preview, {preview: true, isCurrent: () => current === revision});
            if (!html) preview.textContent = '正文预览';
        } catch (error) {
            if (current === revision) preview.textContent = error.message;
        }
    }, 220);
}
document.querySelectorAll('[data-view]').forEach(button => {
    button.onclick = () => {
        panes.dataset.mode = button.dataset.view;
        document.querySelectorAll('[data-view]').forEach(el => el.setAttribute('aria-pressed', el === button));
        schedulePreview();
    };
});
const syntax = {
    heading: ['## ', '', '小标题'], bold: ['**', '**', '粗体'], italic: ['*', '*', '斜体'],
    list: ['- ', '', '列表项'], link: ['[', '](https://)', '链接文字'],
    code: ['\n```java\n', '\n```\n', '代码']
};
document.querySelectorAll('[data-md]').forEach(button => {
    button.onmousedown = event => event.preventDefault();
    button.onclick = () => {
        if (saving) return;
        if (panes.dataset.mode === 'preview') select('[data-view=edit]').click();
        const [left, right, label] = syntax[button.dataset.md];
        const start = content.selectionStart;
        const end = content.selectionEnd;
        const text = content.value.slice(start, end) || label;
        if (content.value.length + left.length + right.length + text.length - (end - start) > content.maxLength) {
            return toast('正文长度已达上限');
        }
        content.setRangeText(left + text + right, start, end);
        content.focus();
        content.setSelectionRange(start + left.length, start + left.length + text.length);
        changed();
    };
});

function syncSelection() {
    selectionButton.disabled = generating || content.selectionStart === content.selectionEnd;
}
content.addEventListener('select', syncSelection);
content.addEventListener('selectionchange', syncSelection);
content.addEventListener('input', syncSelection);
selectionButton.onmousedown = event => event.preventDefault();

const suggestion = select('#suggestion');
const assistant = select('.assistant');
const assistantDialog = select('#assistant-dialog');
const expandAssistant = select('#expand-assistant');
const chat = select('#chat');
const newChat = select('#new-chat');
const polishView = select('#polish-view');
const answer = select('#answer');
const accept = select('#accept');
const ignore = select('#ignore');
const aiTitle = select('#aiTitle');
let pending;

// 放大时移动同一个面板，保留问答、输入、待采纳建议和进行中的请求。
function displayAssistant(expanded) {
    const scroll = select('#chat-feed');
    const offset = scroll.scrollTop;
    const answerOffset = answer.scrollTop;
    const label = expanded ? '收起写作助手' : '放大写作助手';
    expandAssistant.title = label;
    expandAssistant.setAttribute('aria-label', label);
    if (expanded) {
        assistantDialog.append(assistant, select('#toast'));
        assistantDialog.showModal();
    } else {
        select('.studio').append(assistant);
        document.body.append(select('#toast'));
    }
    scroll.scrollTop = offset;
    answer.scrollTop = answerOffset;
    if (expanded || !sheet.contains(document.activeElement)) expandAssistant.focus({preventScroll: true});
}
expandAssistant.onclick = () => assistantDialog.open ? assistantDialog.close() : displayAssistant(true);
assistantDialog.onclose = () => displayAssistant(false);

ignore.onclick = () => {
    suggestion.hidden = true;
    chat.hidden = newChat.hidden = false;
    answer.replaceChildren();
    polishView.replaceChildren();
    pending = null;
};

function setGenerating(busy) {
    generating = busy;
    aiButtons.forEach(button => button.disabled = busy);
    newChat.disabled = busy;
    syncSelection();
}

function writeContent(text, range) {
    if (saving) return toast('正在保存，请稍后再试');
    try {
        content.value = applyReply(content.value, text, content.maxLength, range);
    } catch (error) {
        return toast(error.message);
    }
    if (panes.dataset.mode === 'preview') select('[data-view=edit]').click();
    if (assistantDialog.open) assistantDialog.close();
    const cursor = range.start + text.replace(/\r\n?/g, '\n').length;
    content.setSelectionRange(cursor, cursor);
    content.focus();
    changed();
    toast('已更新正文');
    return true;
}
refreshChat = setupChat({content, readDraft, setGenerating, writeContent});

async function suggest(action) {
    if (generating) return;
    const local = action === 'selection';
    const start = local ? content.selectionStart : 0;
    const end = local ? content.selectionEnd : content.value.length;
    const original = content.value;
    const source = original.slice(start, end);
    if (!source.trim()) return toast(local ? '请选中需要润色的文字' : '请先输入正文');
    if (source.length > 32000) return toast('单次最多处理 32000 个字符，请选中较短的段落');
    const target = action === 'titles' ? titleField : action === 'summary' ? summary : content;
    const previous = target.value;
    setGenerating(true);
    chat.hidden = newChat.hidden = true;
    suggestion.hidden = false;
    ignore.hidden = accept.hidden = true;
    aiTitle.textContent = 'Codex 正在生成…';
    answer.replaceChildren();
    polishView.replaceChildren();
    try {
        const result = await api('codex/' + (local ? 'polish' : action), {content: source});
        aiTitle.textContent = action === 'titles' ? '选择一个标题' : '修改建议';
        pending = {target, previous, start, end, text: result};
        if (action === 'titles') {
            pending.text = result[0];
            result.forEach((value, index) => {
                const option = document.createElement('button');
                option.textContent = value;
                option.setAttribute('aria-pressed', index === 0);
                option.onclick = () => {
                    pending.text = value;
                    [...answer.children].forEach(el => el.setAttribute('aria-pressed', el === option));
                };
                answer.append(option);
            });
        } else if (target === content) {
            aiTitle.textContent = local ? '选段润色与排版' : '全文润色与排版';
            showMarkdown(answer, result, polishView);
        } else {
            answer.textContent = result;
        }
        accept.hidden = false;
    } catch (error) {
        aiTitle.textContent = '未能生成建议';
        answer.textContent = error.message;
    } finally {
        setGenerating(false);
        ignore.hidden = false;
    }
}
aiButtons.forEach(button => button.onclick = () => suggest(button.dataset.ai));
accept.onclick = () => {
    if (!pending) return;
    const {target, previous, start, end, text} = pending;
    if (target === content) {
        if (writeContent(text, {original: previous, start, end})) ignore.click();
        return;
    }
    if (saving) return toast('正在保存，请稍后再试');
    if (target.value !== previous) return toast('原文已修改，为避免覆盖请重新生成');
    if (text.length > target.maxLength) return toast('建议内容超出字数限制，请缩短后再试');
    target.value = text;
    changed();
    ignore.click();
    if (assistantDialog.open) assistantDialog.close();
    target.focus();
    toast('建议已采纳，尚未保存');
};
