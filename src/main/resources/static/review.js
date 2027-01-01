import {prepareCodeBlocks} from './highlight.js';

// 仅处理审核正文，原文折叠区保留可供核对的 Markdown。
prepareCodeBlocks(document.querySelector('.manuscript .prose'), {preview: true});
