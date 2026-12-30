import test from 'node:test';
import assert from 'node:assert/strict';
import {compareLines} from '../../main/resources/static/versions.js';

test('保留重复行、空行与换行差异，同一位置先展示删除再展示新增', () => {
    const blocks = compareLines('一\n二\n三\n四\n', '一\n三\n四\n四\n');
    assert.deepEqual(blocks.map(item => item.kind), ['same', 'removed', 'same', 'added', 'same']);
    assert.deepEqual(compareLines('旧\n', '新').map(item => item.kind), ['removed', 'added']);
    assert.deepEqual(compareLines('', ''), [{kind: 'same', lines: ['']}]);
});

test('大范围修改不构建超大矩阵，对比两侧均可还原原始内容', () => {
    const before = '开头\n' + '旧行\n'.repeat(20000) + '末尾';
    const after = '开头\n' + '新行\n'.repeat(20000) + '末尾';
    const blocks = compareLines(before, after);
    const text = exclude => blocks.filter(b => b.kind !== exclude).flatMap(b => b.lines).join('\n');
    assert.equal(text('added'), before);
    assert.equal(text('removed'), after);
});
