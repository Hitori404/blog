'use strict';

function renderIcons(container) {
    container.querySelectorAll('i[data-icon]').forEach(node => {
        const svg = document.createElementNS('http://www.w3.org/2000/svg', 'svg');
        const use = document.createElementNS(svg.namespaceURI, 'use');
        use.setAttribute('href', '/icons.svg#' + node.dataset.icon);
        svg.setAttribute('class', 'icon ' + node.dataset.icon);
        svg.setAttribute('aria-hidden', 'true');
        svg.append(use);
        node.replaceWith(svg);
    });
}
renderIcons(document);

document.querySelector('#theme')?.addEventListener('click', () => {
    const root = document.documentElement;
    root.dataset.theme = root.dataset.theme === 'dark' ? 'light' : 'dark';
    localStorage.setItem('theme', root.dataset.theme);
});

const find = document.querySelector('#find');
document.querySelector('#search')?.addEventListener('click', () => {
    find.showModal();
    find.querySelector('input').select();
});
document.querySelectorAll('.dismiss').forEach(button => {
    button.onclick = () => button.closest('dialog').close();
});
document.querySelectorAll('dialog').forEach(dialog => {
    dialog.onclick = event => {
        if (event.target === dialog) dialog.close();
    };
});

const posts = document.querySelector('#posts');
function setLayout(layout) {
    posts.dataset.layout = layout;
    document.querySelectorAll('[data-layout]').forEach(button => {
        button.setAttribute('aria-pressed', button.dataset.layout === layout);
    });
}
if (posts) {
    setLayout(localStorage.getItem('layout') === 'list' ? 'list' : 'grid');
    document.querySelectorAll('[data-layout]').forEach(button => {
        button.onclick = () => {
            setLayout(button.dataset.layout);
            localStorage.setItem('layout', button.dataset.layout);
        };
    });
}
document.querySelector('#random')?.addEventListener('click', event => {
    const links = posts.querySelectorAll('.post-link');
    event.currentTarget.href = links[Math.floor(Math.random() * links.length)].href;
});
