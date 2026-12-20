// ==============================================================
// SHARED FEED ENGINE (Powers Main, Waiting Room, and Tags)
// ==============================================================

async function initFeed(config) {
    const feedContainer = document.getElementById(config.containerId);
    const authActions = document.getElementById('auth-actions');
    let isUserLoggedIn = false;

    // 1. Session check to update header buttons
    try {
        const res = await fetch('/api/me');
        if (res.ok) {
            isUserLoggedIn = true;
            const user = await res.json();
            const username = user.email.split('@')[0];

            if (authActions) {
                authActions.innerHTML = `
                    <a href="/create" class="btn-nav btn-nav-primary" style="background-color: var(--success, #34d399); color: #0c0a14;">
                        + Post Meme
                    </a>
                    <a href="/dashboard" class="btn-nav btn-nav-secondary">
                        Dashboard (${escapeHtml(username)})
                    </a>
                    <button type="button" class="btn-nav btn-nav-secondary" id="logoutBtn" style="color: var(--error, #fb7185);">
                        Sign Out
                    </button>
                `;

                document.getElementById('logoutBtn').addEventListener('click', async () => {
                    await fetch('/api/logout', { method: 'POST' });
                    window.location.reload();
                });
            }
        }
    } catch (err) {}

    // 2. Fetch and render posts
    try {
        const res = await fetch(config.endpoint);
        if (!res.ok) throw new Error("Failed to load feed");

        const raw = await res.json();
        const posts = Array.isArray(raw) ? raw : [raw];

        feedContainer.innerHTML = '';

        if (posts.length === 0) {
            feedContainer.innerHTML = `
                <div style="text-align: center; color: var(--muted-color); padding: 5rem 1rem;">
                    <h3>${escapeHtml(config.emptyTitle)}</h3>
                    <p style="margin-top: 0.5rem;">${config.emptySubtitle}</p>
                </div>
            `;
            return;
        }

        posts.forEach(post => {
            const card = document.createElement('article');
            card.className = 'meme-card';
            card.id = `post-${post.id}`;

            const timeStr = new Date(post.createdAt).toLocaleDateString([], {
                month: 'short', day: 'numeric', hour: '2-digit', minute: '2-digit'
            });

            const tagsHtml = post.tags.map(t => {
                const style = getTagStyle(t);
                return `<a href="/t/${encodeURIComponent(t)}" class="tag-pill" style="${style}">#${escapeHtml(t)}</a>`;
            }).join('');

            const isUp = post.userVote === 1 ? 'voted-up' : '';
            const isDown = post.userVote === -1 ? 'voted-down' : '';

            // Clean comment form (Only for logged in users)
            const commentFormHtml = isUserLoggedIn
                ? `
                <form class="comment-form" data-id="${post.id}" data-provenance="${config.provenance}">
                    <input type="text" class="comment-input" placeholder="Write a comment..." maxlength="500" required>
                    <button type="submit" class="btn-nav btn-nav-primary">Send</button>
                </form>
                `
                : `
                <div class="guest-comment-notice">
                    <a href="/login" style="color: var(--primary); text-decoration: none; font-weight: 600;">Sign in</a> to join the conversation.
                </div>
                `;

            card.innerHTML = `
                <div class="card-header-layout">
                    <!-- Edge Score Indicator -->
                    <div class="score-edge">
                        <button type="button" class="score-arrow-btn up-btn ${isUp}" data-id="${post.id}" title="Upvote">▲</button>
                        <span class="score-value" id="score-${post.id}">${post.score}</span>
                        <button type="button" class="score-arrow-btn down-btn ${isDown}" data-id="${post.id}" title="Downvote">▼</button>
                    </div>

                    <!-- Title & Author -->
                    <div class="title-meta-group">
                        <a href="/posts/${post.id}" style="text-decoration: none; color: inherit;">
                            <h2 class="meme-title">${post.title}</h2>
                        </a>
                        <div class="meme-meta">Posted by <strong>${escapeHtml(post.author)}</strong> • ${timeStr}</div>
                    </div>
                </div>

                <!-- Meme Image -->
                <div class="meme-img-container">
                    <img src="${escapeHtml(post.imagePath)}" alt="${escapeHtml(post.title)}" loading="lazy">
                </div>

                <!-- Tags -->
                <div class="card-bottom-tags">
                    ${tagsHtml}
                </div>

                <!-- Comments Area (Hidden by default, empty initial container) -->
                <div class="comments-section">
                    <div style="display: flex; justify-content: space-between; align-items: center;">
                        <strong style="font-size: 0.85rem; color: var(--muted-color);">Comments</strong>
                        <button type="button" class="btn-toggle-comments" data-id="${post.id}" style="background: none; border: none; color: var(--primary); font-size: 0.8rem; cursor: pointer;">
                            💬 View Comments
                        </button>
                    </div>

                    <!-- Dropdown starts completely hidden -->
                    <div class="comments-dropdown hidden" id="dropdown-${post.id}" style="margin-top: 0.75rem;">
                        <div class="comment-list" id="comment-list-${post.id}"></div>
                        ${commentFormHtml}
                    </div>
                </div>
                
                <!-- Share / Direct Link Action Bar -->
                <div class="card-actions-bar">
                    <button type="button" class="btn-share" data-id="${post.id}">
                        🔗 Share Link
                    </button>
                </div>
            `;

            feedContainer.appendChild(card);
            if (config.autoOpenComments) {
                const dropdown = document.getElementById(`dropdown-${post.id}`);
                if (dropdown) {
                    dropdown.classList.remove('hidden');
                    loadComments(post.id);
                }
            }

        });

        // Attach vote events
        document.querySelectorAll('.up-btn').forEach(btn => btn.addEventListener('click', () => handleVote(btn.dataset.id, 1)));
        document.querySelectorAll('.down-btn').forEach(btn => btn.addEventListener('click', () => handleVote(btn.dataset.id, -1)));

        // Toggle Comments View
        document.querySelectorAll('.btn-toggle-comments').forEach(btn => {
            btn.addEventListener('click', () => {
                const postId = btn.dataset.id;
                const dropdown = document.getElementById(`dropdown-${postId}`);
                dropdown.classList.toggle('hidden');

                const isExpanded = !dropdown.classList.contains('hidden');
                btn.textContent = isExpanded ? '✕ Hide Comments' : '💬 View Comments';

                if (isExpanded) {
                    loadComments(postId);
                }
            });
        });

        // Submit Comment
        document.querySelectorAll('.comment-form').forEach(form => {
            form.addEventListener('submit', async (e) => {
                e.preventDefault();
                const postId = form.dataset.id;
                const input = form.querySelector('.comment-input');
                const content = input.value.trim();
                const provenance = form.dataset.provenance;

                if (!content) return;

                try {
                    const res = await fetch(`/api/posts/${postId}/comments`, {
                        method: 'POST',
                        headers: { 'Content-Type': 'application/json' },
                        body: JSON.stringify({ content, provenance })
                    });

                    if (res.status === 401) {
                        alert("You must sign in to leave a comment!");
                        window.location.href = '/login';
                        return;
                    }

                    if (res.ok) {
                        input.value = '';
                        loadComments(postId);
                    } else {
                        const err = await res.text();
                        alert(err || "Failed to post comment.");
                    }
                } catch (e) {
                    alert("Network error posting comment.");
                }
            });
        });

        document.querySelectorAll('.btn-share').forEach(btn => {
            btn.addEventListener('click', async () => {
                const postId = btn.dataset.id;
                const directUrl = `${window.location.origin}/posts/${postId}`;

                try {
                    await navigator.clipboard.writeText(directUrl);
                    btn.classList.add('copied');
                    btn.innerHTML = '✓ Copied Link!';

                    setTimeout(() => {
                        btn.classList.remove('copied');
                        btn.innerHTML = '🔗 Share Link';
                    }, 2000);
                } catch (e) {
                    prompt("Copy direct link:", directUrl);
                }
            });
        });

    } catch (e) {
        feedContainer.innerHTML = `<p style="color: var(--error);">Error loading feed.</p>`;
    }
}

// Reusable Vote Handler
async function handleVote(postId, direction) {
    try {
        const res = await fetch(`/api/posts/${postId}/vote`, {
            method: 'POST',
            headers: { 'Content-Type': 'application/json' },
            body: JSON.stringify({ vote: direction })
        });

        if (res.status === 401) {
            alert("You must sign in to vote!");
            window.location.href = '/login';
            return;
        }
        if (!res.ok) return;

        const result = await res.json();
        const scoreEl = document.getElementById(`score-${postId}`);
        if (scoreEl) scoreEl.textContent = result.newScore;

        const postCard = document.getElementById(`post-${postId}`);
        const upBtn = postCard.querySelector('.up-btn');
        const downBtn = postCard.querySelector('.down-btn');

        upBtn.classList.toggle('voted-up', result.userVote === 1);
        downBtn.classList.toggle('voted-down', result.userVote === -1);
    } catch (err) {}
}

// Reusable Comments Loader
async function loadComments(postId) {
    const listEl = document.getElementById(`comment-list-${postId}`);
    listEl.innerHTML = '<p style="color: var(--muted-color); font-size: 0.8rem;">Loading comments...</p>';

    try {
        const res = await fetch(`/api/posts/${postId}/comments`);
        const comments = await res.json();
        listEl.innerHTML = '';

        if (comments.length === 0) {
            listEl.innerHTML = '<p style="color: var(--muted-color); font-size: 0.8rem;">No comments yet. Be the first!</p>';
            return;
        }

        comments.forEach(c => {
            const item = document.createElement('div');
            item.className = 'comment-item';

            let badgeClass = 'badge-main';
            let badgeLabel = 'Main';
            if (c.provenance === 'Waiting') {
                badgeClass = 'badge-waiting';
                badgeLabel = 'Waiting';
            } else if (c.provenance.startsWith('Tag')) {
                badgeClass = 'badge-tag';
                badgeLabel = c.provenance;
            }

            item.innerHTML = `
                <div class="comment-header">
                    <strong>${escapeHtml(c.author)}</strong>
                    <span class="provenance-badge ${badgeClass}">${badgeLabel}</span>
                </div>
                <div class="comment-content">${c.content}</div>
            `;
            listEl.appendChild(item);
        });
    } catch (e) {
        listEl.innerHTML = '<p style="color: var(--error); font-size: 0.8rem;">Failed to load comments.</p>';
    }
}

// Deterministic Tag HSL Coloring
function getTagStyle(tagName) {
    let hash = 0;
    for (let i = 0; i < tagName.length; i++) {
        hash = tagName.charCodeAt(i) + ((hash << 5) - hash);
    }
    const hue = Math.abs(hash) % 360;
    const color = `hsl(${hue}, 85%, 65%)`;
    const bg = `hsla(${hue}, 85%, 65%, 0.12)`;
    const border = `hsla(${hue}, 85%, 65%, 0.35)`;

    return `color: ${color}; border-color: ${border}; background-color: ${bg};`;
}

function escapeHtml(str) {
    return str.replace(/[&<>'"]/g, t => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', "'": '&#39;', '"': '&quot;' }[t] || t));
}