// 与 CodexChatDTO 一致，按 UTF-16 计数。先保留当前稿件和问题，再从最近一轮向前取完整问答。
function chatContext({title, summary, content}, questionLength, turns, selection) {
    const context = selection ? {content: content.slice(selection.start, selection.end)} : {title, summary, content};
    if (selection && !context.content.trim()) throw new Error('请先在正文中选中要讨论的文字');
    let remaining = 32000 - questionLength - context.content.length
        - (context.title?.length || 0) - (context.summary?.length || 0);
    if (remaining < 0) throw new Error('文章和问题合计超过 32000 个字符，请缩短问题或只发送选段');

    const history = [];
    for (let i = turns.length - 1; i >= 0 && history.length < 6; i--) {
        const {question, answer} = turns[i];
        remaining -= question.length + answer.length;
        if (remaining < 0) break;
        history.unshift({question, answer});
    }
    return {...context, history};
}

export function buildChatRequest(draft, question, turns, selection) {
    question = question.trim();
    if (!question) throw new Error('请输入问题或写作要求');
    if (question.length > 2000) throw new Error('问题不能超过 2000 个字符');
    return {...chatContext(draft, question.length, turns, selection), question};
}

export function applyReply(current, text, maxLength, {start, end, original}) {
    if (original !== undefined && original !== current) throw new Error('原文已修改，为避免覆盖请重新生成');
    const result = current.slice(0, start) + text + current.slice(end);
    if (result.length > maxLength) throw new Error('内容超出字数上限，请缩短后再试');
    return result;
}

function action(label, onClick) {
    const button = document.createElement('button');
    button.type = 'button';
    button.textContent = label;
    button.onclick = onClick;
    return button;
}

// 只解析本站 Markdown 预览器转义后的 HTML。先在惰性模板中移除外链图片，避免展示回复时自动发出请求。
export async function showMarkdown(container, source, controls) {
    const raw = document.createElement('div');
    raw.className = 'ai-source';
    raw.textContent = source;
    container.replaceChildren(raw);
    let html;
    try {
        html = await api('preview', {content: source});
    } catch {
        return; // 预览不可用时仍可阅读、复制和采纳原文。
    }
    if (!raw.isConnected || !html) return;
    const template = document.createElement('template');
    template.innerHTML = html;
    for (const image of template.content.querySelectorAll('img')) image.replaceWith(image.alt || '[图片]');
    for (const link of template.content.querySelectorAll('a')) {
        if (!/^https?:\/\//i.test(link.getAttribute('href'))) {
            link.replaceWith(...link.childNodes);
            continue;
        }
        link.target = '_blank';
        link.rel = 'noopener noreferrer';
    }
    const preview = document.createElement('div');
    preview.className = 'prose ai-preview';
    preview.append(template.content);
    container.append(preview);
    raw.hidden = true;
    const toggle = action('源码', () => {
        preview.hidden = !preview.hidden;
        raw.hidden = !preview.hidden;
        toggle.textContent = preview.hidden ? '预览' : '源码';
    });
    controls.prepend(toggle);
}

export function setupChat({content, readDraft, setGenerating, writeContent}) {
    const find = selector => document.querySelector(selector);
    const form = find('#chat-form');
    const question = find('#question');
    const scope = find('#chat-scope');
    const send = find('#chat-send');
    const feed = find('#chat-feed');
    const log = find('#chat-log');
    const status = find('#chat-status');
    const examples = find('#chat-examples');
    const reset = find('#new-chat');
    const hint = find('#chat-hint');
    const turns = [];
    let hasCursor = false;
    content.addEventListener('focus', () => { hasCursor = true; });

    function range() {
        if (scope.value === 'selection') return {start: content.selectionStart, end: content.selectionEnd};
    }

    function refresh() {
        const selection = range();
        const context = selection ? '选段' : '标题、摘要和正文';
        const length = question.value.trim().length;
        send.disabled = question.readOnly || !length;
        try {
            const {history} = chatContext(readDraft(), Math.max(length, 1), turns, selection);
            const included = history.length ? '和最近 ' + history.length + ' 轮问答' : '';
            const notice = turns.length && !history.length ? '长度受限，未附历史。' : '对话仅本页保留。';
            hint.textContent = '随问题发送' + context + included + '。' + notice;
        } catch (error) {
            send.disabled = true;
            hint.textContent = error.message;
        }
    }

    function addAnswer(answer, original, selection) {
        const section = document.createElement('section');
        section.className = 'ai-reply';
        const author = document.createElement('b');
        author.textContent = 'Codex';
        const body = document.createElement('div');
        const controls = document.createElement('div');
        controls.className = 'reply-actions';
        controls.append(action('复制', async () => {
            try {
                await navigator.clipboard.writeText(answer);
                toast('已复制 Markdown');
            } catch {
                toast('复制失败，请切换到源码后手动复制');
            }
        }));
        // 插入只用当前光标，永不删除所选内容。替换严格绑定提问时的原文与范围。
        const insert = action('插入正文', () => {
            const end = hasCursor ? content.selectionEnd : content.value.length;
            const prefix = !hasCursor && end ? '\n\n' : '';
            writeContent(prefix + answer, {start: end, end});
        });
        insert.title = '插入到当前光标或选段之后，未定位光标时追加到文末';
        controls.append(insert);
        if (original) {
            controls.append(action(selection ? '替换选段' : '替换全文', () => {
                if (original !== content.value) return toast('原文已修改，为避免覆盖请重新生成');
                if (!selection && !confirm('用这条回复替换整篇正文？')) return;
                writeContent(answer, {original, start: selection?.start ?? 0, end: selection?.end ?? original.length});
            }));
        }
        section.append(author, body, controls);
        log.append(section);
        showMarkdown(body, answer, controls);
    }

    form.onsubmit = async event => {
        event.preventDefault();
        if (question.readOnly) return;
        const draft = readDraft();
        const selection = range();
        const input = question.value;
        let request;
        try {
            request = buildChatRequest(draft, input, turns, selection);
        } catch (error) {
            return toast(error.message);
        }
        const message = document.createElement('p');
        message.className = 'ai-question';
        message.textContent = request.question;
        examples.hidden = true;
        log.append(message);
        question.readOnly = scope.disabled = send.disabled = true;
        question.value = '';
        setGenerating(true);
        status.textContent = 'Codex 正在思考…';
        feed.scrollTop = feed.scrollHeight;
        try {
            const answer = await api('codex/chat', request);
            status.textContent = '';
            turns.push({question: request.question, answer});
            addAnswer(answer, draft.content, selection);
            feed.scrollTop = message.offsetTop;
        } catch (error) {
            message.remove();
            question.value = input;
            status.textContent = error.message;
            feed.scrollTop = feed.scrollHeight;
        } finally {
            question.readOnly = scope.disabled = false;
            setGenerating(false);
            refresh();
        }
    };
    question.onkeydown = event => {
        if (event.key !== 'Enter' || event.shiftKey || event.isComposing || event.keyCode === 229) return;
        event.preventDefault();
        if (!send.disabled) form.requestSubmit();
    };
    question.oninput = scope.onchange = refresh;
    content.addEventListener('selectionchange', refresh);
    examples.querySelectorAll('button').forEach(button => button.onclick = () => {
        question.value = button.textContent;
        question.focus();
        refresh();
    });
    reset.onclick = () => {
        if (turns.length && !confirm('清空本页的问答记录？草稿不会改变。')) return;
        turns.length = 0;
        log.replaceChildren();
        status.textContent = question.value = '';
        examples.hidden = false;
        question.focus();
        refresh();
    };
    refresh();
    return refresh;
}
