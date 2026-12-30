async function copyCode(block) {
    // 只复制代码文本，不能混入工具栏或语法高亮标签。
    try {
        await navigator.clipboard.writeText(block.textContent);
        return true;
    } catch {
        // 非安全上下文可能没有 Clipboard API。最后保留选区，便于手动复制。
        const selection = window.getSelection();
        const range = document.createRange();
        range.selectNodeContents(block);
        selection.removeAllRanges();
        selection.addRange(range);
        if (!document.execCommand?.('copy')) return false;
        selection.removeAllRanges();
        return true;
    }
}

export function prepareCodeBlocks(prose) {
    for (const block of prose.querySelectorAll('pre > code')) {
        const language = [...block.classList].find(name => name.startsWith('language-'))?.slice(9);
        if (window.hljs && (!language || hljs.getLanguage(language))) hljs.highlightElement(block);
        const pre = block.parentElement;
        const frame = document.createElement('div');
        frame.className = 'code-frame';
        const tools = document.createElement('div');
        tools.className = 'between';
        const label = document.createElement('span');
        label.textContent = language || '代码';
        const button = document.createElement('button');
        button.type = 'button';
        button.textContent = '复制代码';
        button.setAttribute('aria-live', 'polite');
        let timer;
        button.onclick = async () => {
            const copied = await copyCode(block).catch(() => false);
            button.textContent = copied ? '已复制' : '请手动复制';
            clearTimeout(timer);
            timer = setTimeout(() => button.textContent = '复制代码', 2300);
        };
        tools.append(label, button);
        pre.replaceWith(frame);
        frame.append(tools, pre);
    }
}
