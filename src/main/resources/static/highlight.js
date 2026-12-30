import {diagramType, renderDiagrams} from './diagrams.js';

const visibleLines = 8;

// 例如 java title="Hello.java" {2,4-6}。忽略无法识别的附加参数，照常显示原始代码。
export function fenceOptions(info, lineCount) {
    const title = /(?:^|\s)title=(?:"([^"]*)"|([^\s"]+))/.exec(info);
    const rest = title ? info.replace(title[0], '') : info;
    const spec = /(?:^|\s)\{([\d,-]+)\}(?:\s|$)/.exec(rest)?.[1];
    // 差分标记区间，重叠范围只需扫描一次，越界的行号不会增加内存占用。
    const marks = new Int32Array(lineCount + 1);
    for (const range of spec?.split(',') || []) {
        if (!/^\d+(-\d+)?$/.test(range)) continue;
        const [start, end = start] = range.split('-').map(Number);
        if (start < 1 || start > end || start > lineCount) continue;
        marks[start - 1]++;
        marks[Math.min(end, lineCount)]--;
    }
    for (let i = 1; i < lineCount; i++) marks[i] += marks[i - 1];
    return {filename: title?.[1] ?? title?.[2], highlighted: index => marks[index] > 0};
}

function element(tag, className, text) {
    const node = document.createElement(tag);
    node.className = className;
    if (text) node.textContent = text;
    return node;
}

function icon(name) {
    const svg = document.createElementNS('http://www.w3.org/2000/svg', 'svg');
    const use = document.createElementNS(svg.namespaceURI, 'use');
    use.setAttribute('href', '/icons.svg#' + name);
    svg.setAttribute('class', 'icon');
    svg.setAttribute('aria-hidden', 'true');
    svg.append(use);
    return svg;
}

function label(button, name, description) {
    button.title = description;
    button.setAttribute('aria-label', description);
    button.replaceChildren(icon(name));
}

function tool(name, description) {
    const button = element('button', 'code-tool');
    button.type = 'button';
    label(button, name, description);
    return button;
}

// 始终复制 CommonMark 输出的原文，包含尾部换行，不从分行后的 DOM 拼接。
async function copyCode(source, frame) {
    try {
        await navigator.clipboard.writeText(source);
        return true;
    } catch {
        const area = element('textarea', 'code-clipboard');
        const previous = document.activeElement;
        area.value = source;
        area.readOnly = true;
        frame.append(area);
        try {
            area.select();
            return document.execCommand('copy');
        } catch {
            return false;
        } finally {
            area.remove();
            previous?.focus({preventScroll: true});
        }
    }
}

function copyButton(source, frame) {
    const button = tool('copy', '复制代码');
    const text = element('span', '', '复制');
    text.setAttribute('aria-live', 'polite');
    button.append(text);
    let timer;
    button.onclick = async () => {
        const copied = await copyCode(source, frame);
        button.classList.add('copy-result');
        text.textContent = copied ? '已复制' : '复制失败';
        clearTimeout(timer);
        timer = setTimeout(() => {
            button.classList.remove('copy-result');
            text.textContent = '复制';
        }, 2300);
    };
    return button;
}

function openFullscreen(frame, button) {
    const dialog = element('dialog', 'code-dialog');
    dialog.setAttribute('aria-label', '全屏代码');
    const space = element('div', 'code-placeholder');
    space.style.height = frame.getBoundingClientRect().height + 'px';
    frame.replaceWith(space);
    document.body.append(dialog);
    dialog.append(frame);
    label(button, 'shrink', '退出全屏');
    dialog.onclose = () => {
        space.replaceWith(frame);
        dialog.remove();
        label(button, 'full', '全屏查看');
        button.focus({preventScroll: true});
    };
    dialog.showModal();
    button.focus();
}

function toolbar(frame, filename, language, source) {
    const head = element('figcaption', 'code-head');
    const file = element('span', 'code-label');
    file.append(icon('code'));
    if (filename) {
        const title = element('span', 'code-filename', filename);
        title.title = filename;
        file.append(title);
    }
    file.append(element('span', 'code-language', language || '代码'));
    const wrap = tool('wrap', '自动换行');
    wrap.setAttribute('aria-pressed', 'false');
    wrap.onclick = () => wrap.setAttribute('aria-pressed', String(frame.classList.toggle('code-wrap')));
    const full = tool('full', '全屏查看');
    full.onclick = () => {
        const dialog = frame.closest('.code-dialog');
        if (dialog) dialog.close();
        else openFullscreen(frame, full);
    };
    head.append(file, wrap, full, element('span', 'code-divider'), copyButton(source, frame));
    return head;
}

// 先对完整代码做高亮，再拆分文本节点。跨行字符串、注释的每一行均保留原有高亮层级。
function splitLines(block) {
    const lines = [document.createDocumentFragment()];
    const walker = document.createTreeWalker(block, NodeFilter.SHOW_TEXT);
    while (walker.nextNode()) {
        const original = walker.currentNode;
        original.data.split('\n').forEach((part, index) => {
            if (index) lines.push(document.createDocumentFragment());
            if (!part) return;
            let fragment = document.createTextNode(part);
            for (let parent = original.parentNode; parent !== block; parent = parent.parentNode) {
                const token = parent.cloneNode(false);
                token.append(fragment);
                fragment = token;
            }
            lines.at(-1).append(fragment);
        });
    }
    if (lines.length > 1 && !lines.at(-1).hasChildNodes()) lines.pop();
    return lines;
}

function codeLine(fragment, index, highlighted) {
    const line = element('span', 'code-line');
    line.classList.toggle('hot', highlighted);
    const number = element('button', 'line-number', String(index + 1));
    number.type = 'button';
    number.title = '点击行号切换高亮';
    number.setAttribute('aria-label', '高亮第 ' + (index + 1) + ' 行');
    number.setAttribute('aria-pressed', String(highlighted));
    const content = element('span', 'code-text');
    content.append(fragment);
    line.append(number, content);
    return line;
}

function foldButton(frame, count) {
    const button = element('button', 'expand-code');
    button.type = 'button';
    function toggle() {
        const folded = frame.classList.toggle('fold');
        button.setAttribute('aria-expanded', String(!folded));
        button.replaceChildren(icon(folded ? 'below' : 'above'), folded ? '展开全部 ' + count + ' 行' : '收起代码');
    }
    toggle();
    button.onclick = toggle;
    return button;
}

function enhance(block, language, source) {
    const pre = block.parentElement;
    const lines = splitLines(block);
    const {filename, highlighted} = fenceOptions(block.dataset.info || '', lines.length);
    const frame = element('figure', 'code-frame');
    pre.replaceWith(frame);
    frame.append(toolbar(frame, filename, language, source), pre);
    const rows = document.createDocumentFragment();
    lines.forEach((line, index) => rows.append(codeLine(line, index, highlighted(index))));
    block.replaceChildren(rows);
    block.onclick = event => {
        const number = event.target.closest('.line-number');
        if (number) number.setAttribute('aria-pressed', String(number.parentElement.classList.toggle('hot')));
    };
    if (lines.length > visibleLines) frame.append(foldButton(frame, lines.length));
}

export function prepareCodeBlocks(prose, {preview = false, isCurrent = () => true} = {}) {
    const diagrams = [];
    for (const block of prose.querySelectorAll('pre > code')) {
        const language = [...block.classList].find(name => name.startsWith('language-'))?.slice(9);
        const source = block.textContent;
        if (language?.toLowerCase() === 'mermaid' && diagramType(source)) {
            const figure = element('figure', 'diagram', '正在绘制图表…');
            block.parentElement.replaceWith(figure);
            diagrams.push({figure, source});
            continue;
        }
        if (window.hljs && (!language || hljs.getLanguage(language))) hljs.highlightElement(block);
        if (!preview) enhance(block, language, source);
    }
    return renderDiagrams(diagrams, isCurrent);
}
