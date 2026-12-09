const api = '/api/auth/email';
const request = document.querySelector('#request');
const verify = document.querySelector('#verify');
const status = document.querySelector('#status');
const email = document.querySelector('#email');
const code = document.querySelector('#code');
const logout = document.querySelector('#logout');

function show(section, message) {
    request.hidden = section !== 'request';
    verify.hidden = section !== 'verify';
    logout.hidden = section !== 'account';
    status.textContent = message;
}

async function submit(form, endpoint, data, onSuccess) {
    const button = form.querySelector('button[type=submit]');
    button.disabled = true;
    try {
        const response = await fetch(api + endpoint, {
            method: 'POST',
            headers: {'Content-Type': 'application/json'},
            body: JSON.stringify(data)
        });
        if (response.ok) {
            await onSuccess(response);
        } else if (response.status === 401) {
            status.textContent = 'Код неверный, уже использован или истёк.';
            code.focus();
        } else if (response.status === 400) {
            status.textContent = 'Проверьте введённые данные.';
        } else {
            status.textContent = 'Не удалось выполнить запрос. Попробуйте позже.';
        }
    } catch {
        status.textContent = 'Нет связи с приложением. Попробуйте ещё раз.';
    } finally {
        button.disabled = false;
    }
}

request.addEventListener('submit', event => {
    event.preventDefault();
    submit(request, '/code', {email: email.value.trim()}, () => {
        show('verify', 'Проверьте почту. Повторно запросить код можно через минуту.');
        code.value = '';
        code.focus();
    });
});

verify.addEventListener('submit', event => {
    event.preventDefault();
    submit(verify, '/verify', {email: email.value.trim(), code: code.value}, async response => {
        show('account', 'Вы вошли как ' + (await response.json()).email);
        logout.focus();
    });
});

document.querySelector('#back').addEventListener('click', () => {
    show('request', '');
    email.focus();
});

logout.addEventListener('click', async () => {
    logout.disabled = true;
    try {
        const response = await fetch(api + '/session', {method: 'DELETE'});
        if (!response.ok) throw new Error();
        show('request', 'Вы вышли из аккаунта.');
        email.focus();
    } catch {
        status.textContent = 'Не удалось завершить сеанс.';
    } finally {
        logout.disabled = false;
    }
});

fetch(api + '/session', {cache: 'no-store'})
    .then(async response => {
        if (response.ok) show('account', 'Вы вошли как ' + (await response.json()).email);
        if (response.status === 404) status.textContent = 'Вход доступен в режиме PostgreSQL.';
    })
    .catch(() => { status.textContent = 'Нет связи с приложением.'; });
