import test from 'node:test';
import assert from 'node:assert/strict';
import {ReadingLog, readingStats, progressAt} from '../../main/resources/static/reading-state.js';

function memory() {
    const storage = new Map();
    return {
        getItem: key => storage.get(key),
        setItem: (key, value) => storage.set(key, value)
    };
}

function article(id, date = '2026-12-30') {
    return {id: String(id), title: '测试 ' + id, publishedAt: date};
}

test('只统计正文非空字符，按 Unicode 码点计数并向上取整', () => {
    assert.deepEqual(readingStats(' \n'), {count: 0, minutes: 1});
    assert.deepEqual(readingStats('文'.repeat(399) + ' \n🌷'), {count: 400, minutes: 1});
    assert.deepEqual(readingStats('文'.repeat(400) + 'a'), {count: 401, minutes: 2});
});

test('正文完全可见时达到 100%，上下边界不会溢出', () => {
    assert.equal(progressAt(0, 0), 1);
    assert.equal(progressAt(0, -10), 1);
    assert.equal(progressAt(-30, 150), 0);
    assert.equal(progressAt(60, 150), 0.4);
    assert.equal(progressAt(180, 150), 1);
});

test('重复阅读保留上次进度，重新发布后重置', () => {
    const log = new ReadingLog(memory());
    const post = article(1);
    log.visit(post);
    log.savePosition(post, 0.42);
    log.visit(article(2));
    log.visit(post);
    assert.deepEqual(log.read().recent.map(entry => entry.id), ['1', '2']);
    assert.equal(log.read().recent[0].position, 0.42);
    log.visit(article(1, '2026-12-31'));
    log.savePosition(post, 0.7);
    assert.equal(log.read().recent[0].position, 0);
});

test('只保留 50 篇最近阅读，清空记录不清收藏，其他窗口不会回填已清除记录', () => {
    const store = memory();
    const log = new ReadingLog(store);
    const second = new ReadingLog(store);
    log.setFavorite(article(1), true);
    second.setFavorite(article(1), true);
    assert.equal(log.read().favorites.length, 1);
    for (let i = 1; i <= 52; i++) log.visit(article(i));
    assert.equal(log.read().recent.length, 50);
    assert.equal(log.read().recent.at(-1).id, '3');
    second.clearRecent();
    log.savePosition(article(52), 0.3);
    assert.deepEqual(log.read().recent, []);
    assert.equal(log.read().favorites[0].id, '1');
    log.setFavorite(article(1), false);
    second.setFavorite(article(1), false);
    assert.deepEqual(second.read().favorites, []);
});

test('忽略损坏记录、越界进度和非文章路径', () => {
    const broken = new ReadingLog({getItem: () => '{'});
    assert.deepEqual(broken.read(), {recent: [], favorites: []});
    const invalid = new ReadingLog({getItem: () => JSON.stringify({
        recent: [{...article(2), position: 2}],
        favorites: [null, article('../admin'), {id: '3', title: ['x']}]
    })});
    assert.deepEqual(invalid.read(), {recent: [], favorites: []});
});
