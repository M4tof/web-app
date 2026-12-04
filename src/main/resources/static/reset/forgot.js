document.addEventListener('DOMContentLoaded', () => {
    const form = document.getElementById('reset-request-form');
    const output = document.getElementById('output');
    const emailInput = document.getElementById('emailInput');

    // Captcha modal elements
    const captchaModal = document.getElementById('captcha-modal');
    const captchaPrompt = document.getElementById('captcha-prompt');
    const captchaImg = document.getElementById('captcha-img');
    const captchaInput = document.getElementById('captcha-input');
    const captchaError = document.getElementById('captcha-error');
    const captchaCancelBtn = document.getElementById('captcha-cancel-btn');
    const captchaConfirmBtn = document.getElementById('captcha-confirm-btn');
    const captchaReloadBtn = document.getElementById('captcha-reload-btn');

    let currentCaptchaId = null;
    const emailRegex = /^[a-zA-Z0-9._%+-]+@[a-zA-Z0-9.-]+\.[a-zA-Z]{2,}$/;

    // 1. Submit email -> Opens CAPTCHA
    form.addEventListener('submit', (e) => {
        e.preventDefault();

        const email = emailInput.value.trim();

        if (!email || !emailRegex.test(email)) {
            showError("Please enter a valid email address.");
            return;
        }

        // Open human verification challenge
        openCaptcha();
    });

    // 2. Fetch fresh CAPTCHA challenge from server
    async function loadNewCaptcha() {
        captchaInput.value = '';
        captchaError.textContent = '';
        captchaPrompt.textContent = 'Loading challenge...';
        captchaImg.style.opacity = '0.3';

        try {
            const res = await fetch('/api/captcha');
            const data = await res.json();

            currentCaptchaId = data.captchaId;
            captchaPrompt.textContent = data.prompt;
            captchaImg.src = data.imageBase64;
            captchaImg.style.opacity = '1';
            captchaInput.focus();
        } catch (err) {
            captchaError.textContent = 'Failed to load challenge from server.';
        }
    }

    function openCaptcha() {
        captchaModal.classList.remove('hidden');
        loadNewCaptcha();
    }

    function closeCaptcha() {
        captchaModal.classList.add('hidden');
    }

    captchaCancelBtn.addEventListener('click', closeCaptcha);
    captchaReloadBtn.addEventListener('click', loadNewCaptcha);

    captchaConfirmBtn.addEventListener('click', () => {
        const answer = captchaInput.value.trim();
        if (!answer) {
            captchaError.textContent = 'Please enter a count.';
            return;
        }

        closeCaptcha();
        submitResetRequest(answer);
    });

    captchaInput.addEventListener('keydown', (e) => {
        if (e.key === 'Enter') {
            e.preventDefault();
            captchaConfirmBtn.click();
        }
    });

    // 3. Dispatch payload to backend
    async function submitResetRequest(captchaAnswer) {
        const payload = {
            email: emailInput.value.trim(),
            captchaId: currentCaptchaId,
            captchaAnswer: captchaAnswer
        };

        output.textContent = "Processing request...";
        output.style.borderColor = 'var(--border)';
        output.style.color = 'var(--muted-color)';

        try {
            const res = await fetch('/api/password-reset/request', {
                method: 'POST',
                headers: { 'Content-Type': 'application/json' },
                body: JSON.stringify(payload)
            });

            const text = await res.text();

            if (res.status === 429) {
                const retryAfter = res.headers.get('Retry-After') || '300';
                showError(`Too many attempts. Rate limit exceeded! Please wait ${retryAfter} seconds.`);
                return;
            }

            if (res.ok) {
                output.style.borderColor = 'var(--success)';
                output.style.color = 'var(--success)';
                output.textContent = text;
                form.reset();
            } else {
                showError(text || "Password reset request failed.");
            }
        } catch (err) {
            showError("Network error communicating with server.");
        }
    }

    function showError(message) {
        output.textContent = message;
        output.style.borderColor = 'var(--error)';
        output.style.color = 'var(--error)';
        setMood(false);
        const logo = document.querySelector('.brand-logo');
        if (logo) {
            logo.src = '/sad.ico';
            logo.classList.add('sad-shake');
            setTimeout(() => logo.classList.remove('sad-shake'), 400);
        }
    }

    // Switches between Happy (: ) ) and Sad (: ( )
    function setMood(isHappy) {
        const logo = document.querySelector('.brand-logo');
        if (logo) {
            logo.src = isHappy ? '/favicon.ico' : '/sad.ico';
        }
    }
});