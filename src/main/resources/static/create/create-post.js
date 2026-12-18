document.addEventListener('DOMContentLoaded', async () => {
    // 1. Auth Guard: Ensure only logged in users can access
    try {
        const res = await fetch('/api/me');
        if (!res.ok) {
            window.location.replace('/loggin/loggin.html');
            return;
        }
    } catch (e) {
        window.location.replace('/loggin/loggin.html');
        return;
    }

    const titleInput = document.getElementById('titleInput');
    const imageFileInput = document.getElementById('imageFileInput');
    const previewImg = document.getElementById('previewImg');
    const previewPlaceholder = document.getElementById('previewPlaceholder');
    const tagsBox = document.getElementById('tagsBox');
    const tagInput = document.getElementById('tagInput');
    const suggestionsDropdown = document.getElementById('suggestionsDropdown');
    const form = document.getElementById('post-form');
    const output = document.getElementById('output');

    const selectedTags = new Set();
    let debounceTimer = null;

    // 2. Image Selection & Live Preview
    imageFileInput.addEventListener('change', () => {
        const file = imageFileInput.files[0];
        if (file) {
            const reader = new FileReader();
            reader.onload = (e) => {
                previewImg.src = e.target.result;
                previewImg.style.display = 'block';
                previewPlaceholder.style.display = 'none';
            };
            reader.readAsDataURL(file);
        } else {
            previewImg.style.display = 'none';
            previewPlaceholder.style.display = 'block';
        }
    });

    // 3. Tag Management Functions
    function addTag(rawName) {
        const clean = rawName.toLowerCase().trim().replace(/[^a-z0-9_-]/g, '');
        if (!clean || selectedTags.has(clean) || selectedTags.size >= 5) return;

        selectedTags.add(clean);

        const chip = document.createElement('div');
        chip.className = 'tag-chip';
        chip.id = `tag-chip-${clean}`;
        chip.innerHTML = `#${escapeHtml(clean)} <span class="remove-tag" data-tag="${clean}">×</span>`;

        tagsBox.insertBefore(chip, tagInput);
        tagInput.value = '';
        closeSuggestions();
    }

    function removeTag(tagName) {
        selectedTags.delete(tagName);
        const chip = document.getElementById(`tag-chip-${tagName}`);
        if (chip) chip.remove();
    }

    tagsBox.addEventListener('click', (e) => {
        if (e.target.classList.contains('remove-tag')) {
            removeTag(e.target.dataset.tag);
        } else {
            tagInput.focus();
        }
    });

    // 4. Tag Input Keypress (Enter or Comma)
    tagInput.addEventListener('keydown', (e) => {
        if (e.key === 'Enter' || e.key === ',') {
            e.preventDefault();
            addTag(tagInput.value);
        } else if (e.key === 'Backspace' && tagInput.value === '' && selectedTags.size > 0) {
            const lastTag = Array.from(selectedTags).pop();
            removeTag(lastTag);
        }
    });

    // 5. Autocomplete Suggestions on Input
    tagInput.addEventListener('input', () => {
        clearTimeout(debounceTimer);
        const query = tagInput.value.trim().toLowerCase();

        if (query.length < 2) {
            closeSuggestions();
            return;
        }

        debounceTimer = setTimeout(async () => {
            try {
                const res = await fetch(`/api/tags/suggest?q=${encodeURIComponent(query)}`);
                if (!res.ok) return;

                const suggestions = await res.json();
                renderSuggestions(suggestions);
            } catch (err) {}
        }, 200);
    });

    function renderSuggestions(list) {
        suggestionsDropdown.innerHTML = '';
        const unselected = list.filter(t => !selectedTags.has(t));

        if (unselected.length === 0) {
            closeSuggestions();
            return;
        }

        unselected.forEach(tag => {
            const item = document.createElement('div');
            item.className = 'suggestion-item';
            item.textContent = '#' + tag;
            item.addEventListener('click', () => addTag(tag));
            suggestionsDropdown.appendChild(item);
        });

        suggestionsDropdown.style.display = 'block';
    }

    function closeSuggestions() {
        suggestionsDropdown.style.display = 'none';
    }

    document.addEventListener('click', (e) => {
        if (!e.target.closest('.tags-wrapper')) {
            closeSuggestions();
        }
    });

    // 6. Form Submission (Sends multipart/form-data to server)
    form.addEventListener('submit', async (e) => {
        e.preventDefault();
        const title = titleInput.value.trim();
        const file = imageFileInput.files[0];

        if (!title) {
            output.textContent = "Please provide a title.";
            output.style.borderColor = "var(--error)";
            output.style.color = "var(--error)";
            return;
        }

        if (!file) {
            output.textContent = "Please select an image file.";
            output.style.borderColor = "var(--error)";
            output.style.color = "var(--error)";
            return;
        }

        const formData = new FormData();
        formData.append('title', title);
        formData.append('image', file);
        formData.append('tags', Array.from(selectedTags).join(','));

        output.textContent = "Uploading meme to Poczekalnia...";
        output.style.borderColor = "var(--border)";
        output.style.color = "var(--muted-color)";
        const submitBtn = document.getElementById('submitPostBtn');
        submitBtn.disabled = true;

        try {
            // Note: Do NOT set Content-Type header; browser sets multipart boundary automatically
            const res = await fetch('/api/posts', {
                method: 'POST',
                body: formData
            });

            const text = await res.text();

            if (res.ok) {
                output.style.borderColor = "var(--success)";
                output.style.color = "var(--success)";
                output.textContent = text;
                form.reset();
                selectedTags.clear();
                document.querySelectorAll('.tag-chip').forEach(c => c.remove());
                previewImg.style.display = 'none';
                previewPlaceholder.style.display = 'block';
            } else {
                output.style.borderColor = "var(--error)";
                output.style.color = "var(--error)";
                output.textContent = text || ("Error: " + res.status);
            }
        } catch (err) {
            output.style.borderColor = "var(--error)";
            output.style.color = "var(--error)";
            output.textContent = "Network error communicating with server.";
        }
        submitBtn.disabled = false;
    });

    function escapeHtml(str) {
        return str.replace(/[&<>'"]/g, t => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', "'": '&#39;', '"': '&quot;' }[t] || t));
    }
});