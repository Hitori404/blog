import test from 'node:test';
import assert from 'node:assert/strict';
import {buildChatRequest, applyReply} from '../../main/resources/static/assistant.js';

const draft = {title: '原题', summary: '摘要', content: '前文\n参数\n后文'};
const selection = {start: 3, end: 5};
const turns = Array.from({length: 8}, (_, i) => ({question: '问题' + i, answer: '答案' + i}));

test('全文带入当前标题、摘要和正文，只附最近六轮问答', () => {
    const request = buildChatRequest(draft, '  继续  ', turns);
    assert.deepEqual(request, {...draft, question: '继续', history: turns.slice(-6)});
    assert.equal(turns.length, 8);
    assert.equal(buildChatRequest({...draft, content: ''}, '列提纲', []).content, '');
});

test('选段只提交选中文字，空选段不回退到发送全文，空问题不会发出', () => {
    assert.deepEqual(buildChatRequest(draft, '怎么填？', [], selection),
        {question: '怎么填？', content: '参数', history: []});
    assert.throws(() => buildChatRequest(draft, '问', [], {start: 0, end: 0}), /选中/);
    assert.throws(() => buildChatRequest(draft, '\n ', []), /问题/);
});

test('按 UTF-16 长度保留能装下的最近完整轮次，不截断原稿或跳过最近一轮', () => {
    const current = {title: '', summary: '', content: '字'.repeat(31992)};
    assert.deepEqual(buildChatRequest(current, '🌐', turns).history, turns.slice(-1));
    assert.deepEqual(buildChatRequest(current, '🌐?', turns).history, []);
    assert.throws(() => buildChatRequest(current, '字'.repeat(9), []), /32000/);
    assert.throws(() => buildChatRequest(draft, '问'.repeat(2001), []), /2000/);
});

test('回复按光标插入会保留选区原文，只有替换时才使用发问时的范围，并拦截过时或超长写入', () => {
    const source = draft.content;
    const reply = '## 新参数';
    assert.equal(applyReply(source, reply, 100, {start: 5, end: 5}), '前文\n参数## 新参数\n后文');
    assert.equal(applyReply(source, reply, 100, {...selection, original: source}), '前文\n## 新参数\n后文');
    assert.throws(() => applyReply(source + '!', reply, 100, {...selection, original: source}), /已修改/);
    assert.throws(() => applyReply(source, reply, 10, selection), /上限/);
});
