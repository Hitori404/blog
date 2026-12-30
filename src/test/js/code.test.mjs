import test from 'node:test';
import assert from 'node:assert/strict';
import {fenceOptions} from '../../main/resources/static/highlight.js';
import {diagramType, renderDiagramSvg} from '../../main/resources/static/diagrams.js';

test('围栏可带含空格的文件名和重叠的高亮区间，超长范围截在最后一行', () => {
    const options = fenceOptions('java title="My Project/App.java" {2,4-6,5-7,9-999999999}', 10);
    assert.equal(options.filename, 'My Project/App.java');
    assert.deepEqual(Array.from({length: 10}, (_, index) => options.highlighted(index)),
        [false, true, false, true, true, true, true, false, true, true]);
});

test('普通围栏和无效高亮参数不改变默认状态，文件名中的花括号不会误触高亮', () => {
    for (const info of ['', 'python', 'text {0,4-2,22}', 'css title="site {1} theme.css"']) {
        const options = fenceOptions(info, 3);
        assert.equal([0, 1, 2].some(options.highlighted), false);
    }
    assert.equal(fenceOptions('java title=App.java', 3).filename, 'App.java');
});

test('只解析三种指定图表，保留普通代码及其他 Mermaid 图表', () => {
    assert.equal(diagramType('\n%% 备注\n  graph LR; A --> B'), 'graph');
    for (const source of ['pie\n "A": 5', 'classDiagram', 'graphical', 'architecture', '%% flowchart', '']) {
        assert.equal(diagramType(source), undefined);
    }
});

test('本地 Mermaid 将流程图两种写法、架构图和时序图输出为独立 SVG', async () => {
    const examples = [
        ['flowchart TD\n A[用户] --> B{登录}', 'flowchart', '用户'],
        ['graph LR; A --> B', 'flowchart', 'B'],
        ['architecture-beta\n group api(cloud)[API]\n service app(server)[Blog] in api\n service db(database)[DB] in api\n app:R -- L:db', 'architecture', 'Blog'],
        ['sequenceDiagram\n participant U as 用户\n U->>S: 请求\n S-->>U: 响应', 'sequence', '请求']
    ];
    await Promise.all(examples.map(async ([source, type, text], index) => {
        const svg = await renderDiagramSvg(source, 'demo-' + index, false);
        assert.match(svg, /^<svg /);
        assert.ok(svg.includes('id="demo-' + index + '"'));
        assert.ok(svg.includes('mermaid-' + type));
        assert.ok(svg.includes(text));
        assert.doesNotMatch(svg, /<style|\sstyle=|<foreignObject/);
    }));
});

test('语法错误只影响当前图，随后仍可按深浅主题渲染', async () => {
    await assert.rejects(renderDiagramSvg('flowchart TD\n A --> [broken])', 'bad', true), /line 2/i);
    const source = 'flowchart LR\n A --> B';
    const light = await renderDiagramSvg(source, 'example', false);
    const dark = await renderDiagramSvg(source, 'example', true);
    assert.notEqual(light, dark);
});

test('图内配置不能覆盖安全策略，图表不生成脚本或外部图片', async () => {
    for (const source of [
        '%%{init: {"securityLevel":"loose"}}%%\ngraph TD\n A --> B',
        'flowchart LR\n %%{init: {"theme":"auto"}}%%\n A --> B',
        '---\nconfig:\n  securityLevel: loose\n---\ngraph TD\n A --> B'
    ]) {
        await assert.rejects(renderDiagramSvg(source, 'invalid', false), /不支持/);
    }
    const svg = await renderDiagramSvg('flowchart LR\n A["<img src=https://example.org/a>"] --> B\n click A "javascript:void(0)"', 'inert', false);
    assert.doesNotMatch(svg, /<(?:script|image|img|foreignObject|a)\b|\sonclick=|\shref=/i);
});
