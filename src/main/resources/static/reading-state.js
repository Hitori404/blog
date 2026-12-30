const key = 'bocchi.reading.v1';
const limit = 50;

export function readingStats(text) {
    const count = [...text.replace(/\s/gu, '')].length;
    return {count, minutes: Math.max(1, Math.ceil(count / 400))};
}

// 最后一行正文进入视口时即算读完，末尾导航不计入进度。
export function progressAt(scroll, end) {
    return end <= 0 ? 1 : Math.max(0, Math.min(1, scroll / end));
}

function validPost(item) {
    return typeof item?.id === 'string' && /^[1-9]\d{0,18}$/.test(item.id)
        && typeof item.title === 'string' && item.title.length <= 200;
}

function validVisit(item) {
    return validPost(item) && typeof item.publishedAt === 'string'
        && Number.isFinite(item.position) && item.position >= 0 && item.position <= 1;
}

// 每次写入前重新读取，避免旧页面关闭时覆盖另一个标签页新增的收藏或清空操作。
export class ReadingLog {
    constructor(storage) {
        this.storage = storage;
    }

    read() {
        const raw = this.storage.getItem(key);
        let data;
        try {
            data = JSON.parse(raw || '{}');
        } catch {
            data = {};
        }
        return {
            recent: Array.isArray(data?.recent) ? data.recent.filter(validVisit).slice(0, limit) : [],
            favorites: Array.isArray(data?.favorites) ? data.favorites.filter(validPost) : []
        };
    }

    write(data) {
        this.storage.setItem(key, JSON.stringify(data));
    }

    visit(post) {
        const data = this.read();
        const last = data.recent.find(item => item.id === post.id && item.publishedAt === post.publishedAt);
        data.recent = data.recent.filter(item => item.id !== post.id).slice(0, limit - 1);
        data.recent.unshift({...post, position: last?.position ?? 0});
        const favorite = data.favorites.find(item => item.id === post.id);
        if (favorite) favorite.title = post.title;
        this.write(data);
        return data;
    }

    savePosition(post, position) {
        const data = this.read();
        const visit = data.recent.find(item => item.id === post.id && item.publishedAt === post.publishedAt);
        if (!visit || visit.position === position) return;
        visit.position = position;
        this.write(data);
    }

    setFavorite({id, title}, saved) {
        const data = this.read();
        const index = data.favorites.findIndex(item => item.id === id);
        if (saved && index === -1) data.favorites.unshift({id, title});
        if (!saved && index !== -1) data.favorites.splice(index, 1);
        this.write(data);
        return data;
    }

    clearRecent() {
        const {favorites} = this.read();
        this.write({recent: [], favorites});
    }
}
