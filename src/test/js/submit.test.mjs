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
        requests.push({path: request.url, headers: request.headers, body});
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
    const submit = env => run(process.execPath, [script, file, 'daily-1'], {
        env: {BLOG_URL: origin, ...env}, windowsHide: true, timeout: 10000
    });
    return {requests, submit};
}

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
