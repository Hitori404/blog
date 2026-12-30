// 按行比较，保留空行和末尾换行。只对差异区求最长公共子序列，限制大文档的内存占用。
export function compareLines(before, after) {
    const left = before.split(/\r\n?|\n/);
    const right = after.split(/\r\n?|\n/);
    let first = 0;
    while (first < left.length && left[first] === right[first]) first++;
    let endLeft = left.length, endRight = right.length;
    while (endLeft > first && endRight > first && left[endLeft - 1] === right[endRight - 1]) {
        endLeft--;
        endRight--;
    }
    const blocks = [];
    function append(kind, line) {
        if (blocks.at(-1)?.kind !== kind) blocks.push({kind, lines: []});
        blocks.at(-1).lines.push(line);
    }
    for (let i = 0; i < first; i++) append('same', left[i]);
    const width = endRight - first + 1;
    const size = (endLeft - first + 1) * width;
    const lengths = size <= 1_000_000 ? new Uint32Array(size) : null;
    if (lengths) {
        for (let i = endLeft - 1; i >= first; i--) {
            for (let j = endRight - 1; j >= first; j--) {
                const k = (i - first) * width + j - first;
                lengths[k] = left[i] === right[j] ? 1 + lengths[k + width + 1]
                    : Math.max(lengths[k + width], lengths[k + 1]);
            }
        }
    }
    let i = first, j = first;
    while (i < endLeft || j < endRight) {
        const k = (i - first) * width + j - first;
        if (i < endLeft && j < endRight && left[i] === right[j]) {
            append('same', left[i++]);
            j++;
        } else if (j === endRight || (i < endLeft && (!lengths || lengths[k + width] >= lengths[k + 1]))) {
            append('removed', left[i++]);
        } else {
            append('added', right[j++]);
        }
    }
    for (; i < left.length; i++) append('same', left[i]);
    return blocks;
}

export async function showVersions(id, current, dirty) {
    const dialog = document.querySelector('#versions');
    const from = dialog.querySelector('#version-from');
    const to = dialog.querySelector('#version-to');
    const status = dialog.querySelector('#version-state');
    const changes = dialog.querySelector('#changes');
    const path = 'articles/' + id + '/revisions';
    let request = 0;

    function load(version) {
        return version ? api(path + '/' + version, undefined, 'GET') : current;
    }
    async function compare() {
        const number = ++request;
        changes.replaceChildren();
        status.textContent = '正在对比…';
        try {
            const [a, b] = await Promise.all([load(from.value), load(to.value)]);
            if (number !== request) return;
            for (const [key, label] of [['title', '标题'], ['summary', '摘要'], ['content', '正文']]) {
                const heading = document.createElement('h3');
                heading.textContent = label;
                changes.append(heading);
                for (const {kind, lines} of compareLines(a[key], b[key])) {
                    const node = document.createElement('pre');
                    node.className = kind;
                    const marker = {same: '  ', removed: '− ', added: '+ '}[kind];
                    node.textContent = marker + lines.join('\n' + marker);
                    changes.append(node);
                }
            }
            status.textContent = changes.querySelector('.added, .removed') ? '− 删除的行　+ 新增的行' : '两个版本内容一致';
            changes.scrollTop = 0;
        } catch (error) {
            if (number === request) status.textContent = error.message;
        }
    }

    from.replaceChildren();
    to.replaceChildren();
    changes.replaceChildren();
    status.textContent = '正在读取版本…';
    dialog.showModal();
    // 重新打开对话框后，上一次的异步结果不应覆盖当前选择。
    dialog.onclose = () => { request++; };
    try {
        const versions = await api(path, undefined, 'GET');
        if (request) return;
        const options = versions.map(item => {
            const date = item.savedAt.replace('T', ' ').slice(0, 19);
            return new Option('v' + item.version + ' · ' + date, item.version);
        });
        from.replaceChildren(...options);
        to.replaceChildren(new Option('当前编辑内容', ''), ...options.map(item => item.cloneNode(true)));
        from.selectedIndex = dirty || versions.length === 1 ? 0 : 1;
        from.onchange = to.onchange = compare;
        await compare();
    } catch (error) {
        if (!request) status.textContent = error.message;
    }
}
