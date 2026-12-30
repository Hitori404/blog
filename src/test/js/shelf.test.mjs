import test from 'node:test';
import assert from 'node:assert/strict';
import {sectionNumbers} from '../../main/resources/static/shelf.js';

test('文章目录按层级编号，返回上级时重新计算子章节编号', () => {
    assert.deepEqual(sectionNumbers([2, 3, 4, 3, 2, 3]), ['1', '1.1', '1.1.1', '1.2', '2', '2.1']);
});

test('空目录和跳级标题不产生占位章节或重复编号', () => {
    assert.deepEqual(sectionNumbers([]), []);
    assert.deepEqual(sectionNumbers([3, 5, 4, 6, 2, 4, 1]), ['1', '1.1', '1.2', '1.2.1', '2', '2.1', '3']);
});
