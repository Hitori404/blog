let engine;
let themeObserver;

// 只识别 Markdown 的 mermaid 围栏中第一个非注释行。其他图表按普通代码展示。
export function diagramType(source) {
    const header = source.split('\n').map(line => line.trim()).find(line => line && !line.startsWith('%%'));
    return /^(flowchart|graph|architecture-beta|sequenceDiagram)(?=\s|;|$)/.exec(header)?.[1];
}

async function loadEngine() {
    const {mermaid, flowchart, architecture, sequence} = await import('./vendor/mermaid.min.js');
    await mermaid.registerPlugins([flowchart, architecture, sequence]);
    // 用 SVG 绘图属性代替内联 CSS，遵守站点现有 CSP。没有加载 HTML 标签或交互插件。
    mermaid.initialize({
        startOnLoad: false,
        securityLevel: 'stricter',
        imageLabels: false,
        linkSchemes: [],
        output: {cssVariables: false, dataAst: false},
        fontFamily: '"Segoe UI", "Microsoft YaHei", sans-serif',
        flowchart: {useMaxWidth: false},
        architecture: {useMaxWidth: false, padding: 22, iconSize: 64},
        sequence: {useMaxWidth: false, width: 94, height: 48, actorMargin: 18, diagramMarginX: 8}
    });
    return mermaid;
}

export async function renderDiagramSvg(source, id, dark) {
    // 不允许图内指令改写站点配置。带 YAML 前言的围栏也不会通过上面的类型检查。
    if (!diagramType(source) || /%%\s*\{/.test(source)) {
        throw new Error('不支持该类型或图表内的配置指令。');
    }
    engine ??= loadEngine();
    const mermaid = await engine.catch(() => {
        throw new Error('本地图表组件加载失败，请刷新页面重试。');
    });
    const config = {
        theme: dark ? 'dark' : 'default',
        themeVariables: dark
            ? {mainBkg: '#253854', nodeBorder: '#ffa1ca', background: '#162339', lineColor: '#a8bad1'}
            : {mainBkg: '#ffedf6', nodeBorder: '#bc326c', background: '#f7f6fa', lineColor: '#545e77'}
    };
    const {svg} = await mermaid.render(id, source, {config});
    // Mermaid 13 即使关闭 CSS 变量也会在根标签留下空 style，解析前移除以免触发 CSP。
    return svg.replace(/^(<svg [^>]*?) style=""/, '$1');
}

// 仅插入 SVG 图形，保留文字，移除超链接、外部资源与交互属性。绝不执行 bindFunctions。
function staticDrawing(markup) {
    const svg = new DOMParser().parseFromString(markup, 'image/svg+xml').documentElement;
    if (svg.localName !== 'svg' || svg.namespaceURI !== 'http://www.w3.org/2000/svg') {
        throw new Error('图表输出无效。');
    }
    for (const link of svg.querySelectorAll('a')) link.replaceWith(...link.childNodes);
    for (const node of [svg, ...svg.querySelectorAll('*')]) {
        if (node.namespaceURI !== svg.namespaceURI ||
            !/^(svg|g|defs|marker|path|rect|line|circle|ellipse|polygon|polyline|text|tspan|title|desc|linearGradient|stop|clipPath)$/.test(node.localName)) {
            node.remove();
            continue;
        }
        for (const attribute of [...node.attributes]) {
            if (/^(?:on|style$|href$)/i.test(attribute.localName) || /url\(\s*[^#]/i.test(attribute.value)) {
                node.removeAttributeNode(attribute);
            }
        }
    }
    return svg;
}

async function draw({figure, source}, index, dark, isCurrent) {
    try {
        const markup = await renderDiagramSvg(source, 'diagram-' + index, dark);
        if (!isCurrent() || !figure.isConnected) return;
        figure.replaceChildren(staticDrawing(markup));
        figure.classList.remove('diagram-error');
    } catch (error) {
        if (!isCurrent() || !figure.isConnected) return;
        figure.classList.add('diagram-error');
        const hint = error.code === 'SYNTAX' ? 'Mermaid 图表语法错误' : 'Mermaid 图表渲染失败';
        figure.textContent = hint + '\n' + String(error.message).slice(0, 240);
    }
}

// 每页只有一个正文或预览区，每次预览替换上一次监听。正文版本、主题和节点均须仍有效。
export async function renderDiagrams(diagrams, isCurrent) {
    themeObserver?.disconnect();
    if (!diagrams.length) return;
    const root = document.documentElement;
    let version = 0;
    function refresh() {
        if (!isCurrent()) return;
        const expected = ++version;
        const current = () => expected === version && isCurrent();
        const dark = root.dataset.theme === 'dark';
        return Promise.all(diagrams.map((diagram, index) => draw(diagram, index, dark, current)));
    }
    themeObserver = new MutationObserver(refresh);
    themeObserver.observe(root, {attributes: true, attributeFilter: ['data-theme']});
    await refresh();
}
