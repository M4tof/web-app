document.addEventListener('DOMContentLoaded', async () => {
    try {
        const res = await fetch('/api/app-info');
        if (!res.ok) return;

        const info = await res.json();
        const badge = document.createElement('div');
        badge.id = 'env-badge';
        badge.className = 'env-badge ' + info.mode.toLowerCase();

        if (info.mode === 'DEV') {
            badge.innerHTML = '<span>🛠️</span> DEV (Console Mail)';
            // Subtle amber glow on background for Dev
            document.body.style.backgroundImage = 'radial-gradient(circle at top right, rgba(251, 191, 36, 0.04), transparent 400px)';
        } else {
            badge.innerHTML = '<span>🚀</span> ONLINE (SMTP Active)';
            // Subtle magenta glow on background for Release
            document.body.style.backgroundImage = 'radial-gradient(circle at top right, rgba(244, 63, 94, 0.08), transparent 450px)';
        }

        document.body.appendChild(badge);
    } catch (e) {}
});