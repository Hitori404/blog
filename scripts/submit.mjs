// Node.js 24。只向配置好的博客投稿，凭据不从命令行读取，不写入文件。
import { readFile } from 'node:fs/promises';
import { createHash } from 'node:crypto';

const { BLOG_URL, BLOG_AUTHOR, BLOG_AUTHOR_PASSWORD, BLOG_AUTHOR_TOKEN } = process.env;
const [file, key] = process.argv.slice(2);
const submissions = '/api/author/submissions';
let cookie;
let csrf;

function siteOrigin() {
    if (!BLOG_URL) throw new Error('请设置 BLOG_URL');
    const url = new URL(BLOG_URL);
    const local = ['localhost', '127.0.0.1', '[::1]'].includes(url.hostname);
    if (url.username || url.password || url.pathname !== '/' || url.search || url.hash ||
        !(url.protocol === 'https:' || local && url.protocol === 'http:')) {
        throw new Error('BLOG_URL 必须是 HTTPS 站点根地址，本机测试可用 HTTP');
    }
    return url.origin;
}

async function request(path, options = {}) {
    const headers = new Headers(options.headers);
    if (BLOG_AUTHOR_TOKEN) headers.set('Authorization', 'Bearer ' + BLOG_AUTHOR_TOKEN);
    if (cookie) headers.set('Cookie', cookie);
    if (csrf) headers.set('X-CSRF-TOKEN', csrf);
    const response = await fetch(siteOrigin() + path, {
        ...options, headers, redirect: 'manual', signal: AbortSignal.timeout(20000)
    });
    // 登录成功后 Spring Security 会更换会话标识，绝不跟随重定向转发凭据。
    for (const value of response.headers.getSetCookie()) {
        if (value.startsWith('JSESSIONID=')) cookie = value.split(';')[0];
    }
    return response;
}

async function pageToken(path) {
    const response = await request(path);
    const html = await response.text();
    const token = html.match(/<meta name="csrf" content="([^"]+)"/)?.[1];
    if (!response.ok || !token || !cookie) throw new Error('无法建立作者会话，请检查博客地址和初始化状态');
    return token;
}

async function login() {
    if (BLOG_AUTHOR_TOKEN) return;
    if (!BLOG_AUTHOR || !BLOG_AUTHOR_PASSWORD || BLOG_AUTHOR === 'admin') {
        throw new Error('请配置普通作者的 BLOG_AUTHOR 和 BLOG_AUTHOR_PASSWORD，或使用 BLOG_AUTHOR_TOKEN');
    }
    const body = new URLSearchParams({
        username: BLOG_AUTHOR, password: BLOG_AUTHOR_PASSWORD, _csrf: await pageToken('/admin/login')
    });
    const response = await request('/admin/login', {method: 'POST', body});
    const location = response.headers.get('location');
    if (response.status !== 302 || !location || new URL(location, siteOrigin()).pathname !== '/author') {
        throw new Error('作者登录失败，请检查账号密码或启用状态');
    }
    csrf = await pageToken('/author');
}

async function api(path, body, requestKey) {
    const headers = {'Content-Type': 'application/json'};
    if (requestKey) headers['Idempotency-Key'] = requestKey;
    const response = await request(path, {method: body ? 'POST' : 'GET', headers, body: JSON.stringify(body)});
    const result = await response.json().catch(() => null);
    if (!response.ok || result?.code !== 0) {
        throw new Error('投稿接口返回 HTTP ' + response.status + '，业务码 ' + (result?.code ?? '未知'));
    }
    return result.data;
}

async function run() {
    if (!file) throw new Error('用法为 node scripts/submit.mjs <文章.md> [投稿标识] 或 node scripts/submit.mjs --list');
    siteOrigin();
    let draft;
    if (file !== '--list') {
        const markdown = (await readFile(file, 'utf8')).trimStart().replaceAll('\r\n', '\n');
        const [heading, ...lines] = markdown.split('\n');
        const title = heading.match(/^#\s+(.+)$/)?.[1].trim();
        const content = lines.join('\n').replace(/^\n+/, '');
        if (!title || !content.trim() || title.length > 200 || content.length > 100000) {
            throw new Error('请使用一级标题和非空正文，标题最多 200 字符，正文最多 10 万字符');
        }
        if (key && !/^[a-zA-Z0-9._-]{1,80}$/.test(key)) throw new Error('投稿标识格式无效');
        draft = {title, content};
    }
    await login();
    try {
        if (!draft) {
            const items = await api(submissions);
            console.log(JSON.stringify(items.map(({id, title, status, visible}) => ({id, title, status, visible}))));
            return;
        }
        const requestKey = key || createHash('sha256').update(JSON.stringify(draft)).digest('hex');
        let item = await api(submissions, draft, requestKey);
        if (item.status === 'DRAFT') {
            item = await api(submissions + '/' + item.id + '/submit', {version: item.version});
        }
        if (!['PENDING', 'PUBLISHED'].includes(item.status)) throw new Error('稿件已退回，请在投稿区查看修改意见');
        console.log(JSON.stringify({id: item.id, status: item.status, version: item.version}));
    } finally {
        if (csrf) {
            await request('/admin/logout', {method: 'POST'}).catch(() => console.error('会话未能主动注销'));
        }
    }
}

run().catch(error => {
    console.error(error instanceof TypeError ? '无法连接博客，请检查站点地址或网络' : error.message);
    process.exitCode = 1;
});
