// Node.js 24。只向配置好的博客投稿，凭据不从命令行读取，不写入文件。
import { readFile } from 'node:fs/promises';
import { createHash } from 'node:crypto';

const { BLOG_URL, BLOG_AUTHOR, BLOG_AUTHOR_PASSWORD, BLOG_AUTHOR_TOKEN } = process.env;
const submissions = '/api/author/submissions';
const categories = '/api/author/categories';
const usage = '用法为 node scripts/submit.mjs <文章.md> [投稿标识] [--category 名称]，' +
    '或 --list、--categories、--create-category 名称、--rename-category 分类ID 版本 新名称、' +
    '--delete-category 分类ID 版本、--move 稿件ID 原分类ID或null 目标分类ID';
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

async function api(path, body, requestKey, method = body ? 'POST' : 'GET') {
    const headers = {'Content-Type': 'application/json'};
    if (requestKey) headers['Idempotency-Key'] = requestKey;
    const response = await request(path, {method, headers, body: JSON.stringify(body)});
    const result = await response.json().catch(() => null);
    if (!response.ok || result?.code !== 0) {
        throw new Error('投稿接口返回 HTTP ' + response.status + '，业务码 ' + (result?.code ?? '未知'));
    }
    return result.data;
}

function positive(value) {
    if (!/^[1-9]\d*$/.test(value) || !Number.isSafeInteger(Number(value))) throw new Error(usage);
    return Number(value);
}

function categoryName(value) {
    const name = value.trim();
    if (!name || name.length > 50 || /[\/\\\x00-\x1f\x7f]/.test(name)) {
        throw new Error('分类名称应为 1 至 50 个字符，不能包含路径分隔符或控制字符');
    }
    return name;
}

function managementCommand([command, first, second, third, ...extra]) {
    if (extra.length) throw new Error(usage);
    if (command === '--list' && first === undefined) {
        return async () => (await api(submissions)).map(({id, title, status, visible, categoryId}) =>
            ({id, title, status, visible, categoryId}));
    }
    if (command === '--categories' && first === undefined) return () => api(categories);
    if (command === '--create-category' && first && second === undefined) {
        const name = categoryName(first);
        return () => api(categories, {name});
    }
    if (command === '--rename-category' && third) {
        const path = categories + '/' + positive(first);
        const body = {name: categoryName(third), version: positive(second)};
        return () => api(path, body, undefined, 'PUT');
    }
    if (command === '--delete-category' && second && third === undefined) {
        const path = categories + '/' + positive(first) + '?version=' + positive(second);
        return () => api(path, undefined, undefined, 'DELETE');
    }
    if (command === '--move' && third) {
        const path = submissions + '/' + positive(first) + '/category';
        const body = {previousId: second === 'null' ? null : positive(second), targetId: positive(third)};
        return () => api(path, body, undefined, 'PUT');
    }
    throw new Error(usage);
}

async function run() {
    const [file, ...args] = process.argv.slice(2);
    if (!file) throw new Error(usage);
    siteOrigin();
    let draft;
    let key;
    let suggestion;
    const command = file.startsWith('--') && managementCommand([file, ...args]);
    if (!command) {
        if (args.at(-2) === '--category') suggestion = categoryName(args.splice(-2)[1]);
        if (args.length > 1 || args[0]?.startsWith('--')) throw new Error(usage);
        [key] = args;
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
        if (command) {
            console.log(JSON.stringify(await command()));
            return;
        }
        const requestKey = key || createHash('sha256').update(JSON.stringify(draft)).digest('hex');
        let item = await api(submissions, draft, requestKey);
        if (item.status === 'DRAFT') {
            item = await api(submissions + '/' + item.id + '/submit', {version: item.version, categoryName: suggestion});
        }
        if (!['PENDING', 'PUBLISHED'].includes(item.status)) throw new Error('稿件已退回，请在投稿区查看修改意见');
        console.log(JSON.stringify({id: item.id, status: item.status, version: item.version, categoryId: item.categoryId}));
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
