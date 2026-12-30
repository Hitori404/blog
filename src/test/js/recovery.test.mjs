import test from 'node:test';
import assert from 'node:assert/strict';
import {availableDrafts} from '../../main/resources/static/recovery.js';

const current = {title: '标题', summary: '摘要', content: '已保存'};
function storage(items) {
    const data = {getItem(key) { return this[key]; }, 'bocchi:unsaved:bad': '{', other: 'unrelated'};
    items.forEach((item, index) => {
        data['bocchi:unsaved:' + index] = JSON.stringify({...current, time: index, ...item});
    });
    return data;
}

test('恢复按文章隔离，不混入新稿、损坏记录、服务器相同文本或其他文章', () => {
    const store = storage([
        {id: '12', version: 1},
        {id: '12', title: null},
        {id: '3', content: '其他文章'},
        {content: '未命名新稿', title: ''},
        {id: '12', version: 2, summary: '未保存的摘要'}
    ]);
    const copies = availableDrafts(store, '12', 2, current);
    assert.equal(copies.length, 1);
    assert.equal(copies[0].summary, '未保存的摘要');
    assert.equal(copies[0].stale, false);
    const drafts = availableDrafts(store, undefined, undefined, {title: '', summary: '', content: ''});
    assert.equal(drafts.length, 1);
    assert.equal(drafts[0].content, '未命名新稿');
});

test('同篇多窗口的副本按时间排序，过期或暂停的副本再次打开仍需核对', () => {
    const store = storage([
        {id: '9', version: 1, title: '旧窗口'},
        {id: '9', version: 2, title: '恢复后又退出', autoPaused: true},
        {id: '9', version: 2, title: '当前窗口'}
    ]);
    const copies = availableDrafts(store, '9', 2, current);
    assert.deepEqual(copies.map(copy => [copy.title, copy.stale]), [
        ['当前窗口', false], ['恢复后又退出', true], ['旧窗口', true]
    ]);
});
