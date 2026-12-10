const api = '/api/auth/email';
const request = document.querySelector('#request');
const verify = document.querySelector('#verify');
const status = document.querySelector('#status');
const email = document.querySelector('#email');
const code = document.querySelector('#code');
const passwordLogin = document.querySelector('#password-login');
const passwordEmail = document.querySelector('#password-email');
const loginPassword = document.querySelector('#login-password');
const profile = document.querySelector('#account-profile');
const displayName = document.querySelector('#display-name');
const accountPassword = document.querySelector('#account-password');
const setPassword = document.querySelector('#set-password');
const newPassword = document.querySelector('#new-password');
const confirmEmail = document.querySelector('#confirm-email');
const logout = document.querySelector('#logout');
const basketsLink = document.querySelector('#baskets-link');
const query = new URLSearchParams(location.search);
const baskets = new URL('/baskets.html', location.origin);
const uuid = /^[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}$/i;
let account = null;

for (const key of ['invite', 'basket']) {
    const value = query.get(key);
    if (value && uuid.test(value)) baskets.searchParams.set(key, value);
}
basketsLink.href = baskets.href;
const returnToBaskets = query.get('baskets') === '1' || baskets.search !== '';

function openAccount(session) {
    account = session;
    displayName.value = account.displayName ?? '';
    if (returnToBaskets) location.replace(baskets);
    else show('account', 'Вы вошли как ' + account.email);
}

function show(section, message) {
    const signedIn = section === 'account';
    const passwordSetupAllowed = signedIn && account.canSetPassword;
    request.hidden = section !== 'request';
    verify.hidden = section !== 'verify';
    passwordLogin.hidden = section !== 'password';
    profile.hidden = !signedIn;
    accountPassword.hidden = !signedIn;
    setPassword.hidden = !passwordSetupAllowed;
    confirmEmail.hidden = !signedIn || passwordSetupAllowed;
    logout.hidden = !signedIn;
    basketsLink.hidden = !signedIn;
    status.textContent = message;
}

async function submit(form, endpoint, data, onSuccess, method = 'POST') {
    const button = form.querySelector('button[type=submit]');
    button.disabled = true;
    try {
        const response = await fetch(api + endpoint, {
            method,
            headers: {'Content-Type': 'application/json'},
            body: JSON.stringify(data)
        });
        if (response.ok) {
            await onSuccess(response);
        } else if (response.status === 401 && form === verify) {
            status.textContent = 'Код неверный, уже использован или истёк.';
            code.focus();
        } else if (response.status === 401 && form === passwordLogin) {
            status.textContent = 'Не удалось войти. Проверьте email и пароль или войдите по коду.';
            loginPassword.focus();
        } else if (response.status === 403 && form === setPassword) {
            account.canSetPassword = false;
            newPassword.value = '';
            show('account', 'Чтобы сохранить пароль, снова подтвердите email.');
        } else if (response.status === 401 && (form === setPassword || form === profile)) {
            account = null;
            newPassword.value = '';
            show('request', 'Сеанс истёк. Войдите снова по коду.');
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
        openAccount(await response.json());
        if (!returnToBaskets) newPassword.focus();
    });
});

passwordLogin.addEventListener('submit', event => {
    event.preventDefault();
    submit(passwordLogin, '/password', {email: passwordEmail.value.trim(), password: loginPassword.value},
        async response => {
            loginPassword.value = '';
            openAccount(await response.json());
            if (!returnToBaskets) basketsLink.focus();
        });
});

profile.addEventListener('submit', event => {
    event.preventDefault();
    submit(profile, '/profile', {displayName: displayName.value}, async response => {
        account = await response.json();
        displayName.value = account.displayName ?? '';
        show('account', account.displayName ? 'Имя сохранено.' : 'Имя очищено.');
    }, 'PUT');
});

setPassword.addEventListener('submit', event => {
    event.preventDefault();
    submit(setPassword, '/password', {password: newPassword.value}, () => {
        newPassword.value = '';
        account.canSetPassword = false;
        show('account', 'Пароль сохранён.');
        basketsLink.focus();
    }, 'PUT');
});

document.querySelector('#use-password').addEventListener('click', () => {
    passwordEmail.value = email.value;
    show('password', '');
    (passwordEmail.value ? loginPassword : passwordEmail).focus();
});

document.querySelector('#use-code').addEventListener('click', () => {
    email.value = passwordEmail.value;
    loginPassword.value = '';
    show('request', '');
    email.focus();
});

document.querySelector('#back').addEventListener('click', () => {
    show('request', '');
    email.focus();
});

confirmEmail.addEventListener('click', () => {
    email.value = account.email;
    show('request', 'Запросите код, чтобы подтвердить email и задать пароль.');
    request.querySelector('button[type=submit]').focus();
});

logout.addEventListener('click', async () => {
    logout.disabled = true;
    try {
        const response = await fetch(api + '/session', {method: 'DELETE'});
        if (!response.ok) throw new Error();
        account = null;
        newPassword.value = '';
        loginPassword.value = '';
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
        if (response.ok) openAccount(await response.json());
        if (response.status === 404) status.textContent = 'Вход доступен в режиме PostgreSQL.';
    })
    .catch(() => { status.textContent = 'Нет связи с приложением.'; });
