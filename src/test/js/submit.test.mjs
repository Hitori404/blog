import assert from 'node:assert/strict';
import { execFile } from 'node:child_process';
import { once } from 'node:events';
import { mkdtemp, rmdir, unlink, writeFile } from 'node:fs/promises';
import { createServer } from 'node:http';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { test } from 'node:test';
import { fileURLToPath } from 'node:url';
import { promisify } from 'node:util';

const run = promisify(execFile);
const script = fileURLToPath(new URL('../../../scripts/submit.mjs', import.meta.url));

async function setup(t, respond) {
    const folder = await mkdtemp(join(tmpdir(), 'blog-submission-'));
    const file = join(folder, 'draft.md');
    await writeFile(file, '# 线程安全\r\n\r\n**示例**\r\n');
    const requests = [];
    const server = createServer(async (request, response) => {
        let body = '';
        request.setEncoding('utf8');
        for await (const chunk of request) body += chunk;
        requests.push({method: request.method, path: request.url, headers: request.headers, body});
        respond(request.url, response);
    });
    server.listen(0, '127.0.0.1');
    await once(server, 'listening');
    t.after(async () => {
        server.close();
        await unlink(file);
        await rmdir(folder);
    });
    const origin = 'http://127.0.0.1:' + server.address().port;
    const submit = (env, args = [file, 'daily-1']) => run(process.execPath, [script, ...args], {
        env: {BLOG_URL: origin, ...env}, windowsHide: true, timeout: 10000
    });
    return {requests, submit, file};
}

test('分类建议只随送审发送，重试保持同一投稿标识', async t => {
    const {requests, submit, file} = await setup(t, (path, response) => {
        const status = path.endsWith('/submit') ? 'PENDING' : 'DRAFT';
        response.end(JSON.stringify({code: 0, data: {id: 7, version: 1, status}}));
    });
    const env = {BLOG_AUTHOR_TOKEN: 'test-token'};
    await submit(env, [file, 'daily-1', '--category', ' 并发 ']);
    assert.equal(requests[0].headers['idempotency-key'], 'daily-1');
    assert.deepEqual(JSON.parse(requests[0].body), {title: '线程安全', content: '**示例**\n'});
    assert.deepEqual(JSON.parse(requests[1].body), {version: 1, categoryName: '并发'});
    await assert.rejects(submit(env, [file, '--category', '一级/二级']), /分类名称/);
    assert.equal(requests.length, 2);
});

test('管理分类使用作者入口，修改和删除带版本，移动带原分类，缺参数时不发送', async t => {
    const {requests, submit} = await setup(t, (path, response) => {
        response.end(JSON.stringify({code: 0, data: null}));
    });
    const env = {BLOG_AUTHOR_TOKEN: 'test-token'};
    await submit(env, ['--categories']);
    await submit(env, ['--create-category', '编程']);
    await submit(env, ['--rename-category', '3', '2', '系统设计']);
    await submit(env, ['--move', '7', 'null', '3']);
    await submit(env, ['--delete-category', '3', '3']);
    await assert.rejects(submit(env, ['--delete-category', '3']), /用法/);
    assert.deepEqual(requests.map(r => [r.method, r.path, r.body && JSON.parse(r.body)]), [
        ['GET', '/api/author/categories', ''],
        ['POST', '/api/author/categories', {name: '编程'}],
        ['PUT', '/api/author/categories/3', {name: '系统设计', version: 2}],
        ['PUT', '/api/author/submissions/7/category', {previousId: null, targetId: 3}],
        ['DELETE', '/api/author/categories/3?version=3', '']
    ]);
});

test('只有账号密码时使用新会话与 CSRF 投稿，送审后退出，输出不含凭据', async t => {
    const {requests, submit} = await setup(t, (path, response) => {
        if (path === '/admin/login' && requests.length === 1) {
            response.setHeader('Set-Cookie', 'JSESSIONID=initial; HttpOnly');
            response.end('<meta name="csrf" content="initial-token">');
        } else if (path === '/admin/login') {
            response.writeHead(302, {Location: '/author', 'Set-Cookie': 'JSESSIONID=rotated; HttpOnly'});
            response.end();
        } else if (path === '/author') {
            response.end('<meta name="csrf" content="rotated-token">');
        } else {
            const status = path.endsWith('/submit') ? 'PENDING' : 'DRAFT';
            response.end(JSON.stringify({code: 0, data: {id: 3, version: 1, status}}));
        }
    });
    const result = await submit({BLOG_AUTHOR: 'writer', BLOG_AUTHOR_PASSWORD: 'temporary-pass'});
    assert.deepEqual(requests.map(request => request.path), ['/admin/login', '/admin/login', '/author',
        '/api/author/submissions', '/api/author/submissions/3/submit', '/admin/logout']);
    assert.equal(new URLSearchParams(requests[1].body).get('_csrf'), 'initial-token');
    assert.equal(requests[3].headers.cookie, 'JSESSIONID=rotated');
    assert.equal(requests[3].headers['x-csrf-token'], 'rotated-token');
    assert.equal(requests[3].headers['idempotency-key'], 'daily-1');
    assert.deepEqual(JSON.parse(requests[3].body), {title: '线程安全', content: '**示例**\n'});
    assert.deepEqual(JSON.parse(requests[4].body), {version: 1});
    assert.deepEqual(JSON.parse(result.stdout), {id: 3, version: 1, status: 'PENDING'});
    assert.equal(result.stderr, '');
});

test('令牌投稿遇到已送审稿件直接返回，不重复送审', async t => {
    const {requests, submit} = await setup(t, (path, response) => {
        response.end(JSON.stringify({code: 0, data: {id: 8, version: 2, status: 'PENDING'}}));
    });
    const result = await submit({BLOG_AUTHOR_TOKEN: 'test-token'});
    assert.equal(requests.length, 1);
    assert.equal(requests[0].headers.authorization, 'Bearer test-token');
    assert.equal(requests[0].path, '/api/author/submissions');
    assert.equal(JSON.parse(result.stdout).id, 8);
});

test('不接受管理员账号或远程明文地址，遇到跳转不转发令牌', async t => {
    const {requests, submit} = await setup(t, (path, response) => {
        response.writeHead(302, {Location: '/other'});
        response.end();
    });
    await assert.rejects(submit({BLOG_AUTHOR: 'admin', BLOG_AUTHOR_PASSWORD: 'fake'}), /普通作者/);
    await assert.rejects(submit({BLOG_URL: 'http://example.com', BLOG_AUTHOR_TOKEN: 'fake'}), /HTTPS/);
    assert.equal(requests.length, 0);
    await assert.rejects(submit({BLOG_AUTHOR_TOKEN: 'fake'}), /HTTP 302/);
    assert.equal(requests.length, 1);
});
