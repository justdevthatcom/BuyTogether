'use strict';

const $ = id => document.getElementById(id);
const page = new URL(location.href);
const uuid = /^[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}$/i;
let invite = page.searchParams.get('invite');
let selected = null;
let account = null;
let summaries = [];
let busy = false;

const labels = {DRAFT: 'Черновик', OPEN: 'Сбор открыт'};
const currency = new Intl.NumberFormat('ru-RU', {style: 'currency', currency: 'RUB'});

function tell(message) {
    $('feedback').textContent = message;
}

function login() {
    const target = new URL('/login.html', location.origin);
    target.searchParams.set('baskets', '1');
    for (const key of ['invite', 'basket']) {
        const value = page.searchParams.get(key);
        if (value && uuid.test(value)) target.searchParams.set(key, value);
    }
    location.replace(target);
}

async function api(path, method = 'GET', data) {
    let options = {method, cache: 'no-store'};
    if (data !== undefined) {
        options.headers = {'Content-Type': 'application/json'};
        options.body = JSON.stringify(data);
    }
    const response = await fetch('/api' + path, options);
    if (!response.ok) {
        const error = new Error();
        error.status = response.status;
        throw error;
    }
    return response.json();
}

function action(button, handler, missingMessage = 'Сбор или товар недоступен.') {
    return async () => {
        if (busy) return;
        busy = true;
        if (button) button.disabled = true;
        tell('');
        try {
            await handler();
        } catch (error) {
            if (error.status === 401) login();
            else if (error.status === 404) tell(missingMessage);
            else if (error.status === 403) tell('Это действие доступно только организатору.');
            else if (error.status === 409) tell('Действие недоступно в текущем состоянии сбора.');
            else tell('Не удалось выполнить действие. Попробуйте ещё раз.');
        } finally {
            if (button?.isConnected) button.disabled = false;
            busy = false;
        }
    };
}

function setQuery(key, value) {
    if (value === null) page.searchParams.delete(key);
    else page.searchParams.set(key, value);
    history.replaceState(null, '', page);
}

function clearInvite() {
    invite = null;
    setQuery('invite', null);
}

function makeButton(label, handler) {
    const button = document.createElement('button');
    button.type = 'button';
    button.className = 'secondary';
    button.textContent = label;
    button.addEventListener('click', action(button, handler));
    return button;
}

function renderList() {
    const entries = summaries.map(summary => {
        const li = document.createElement('li');
        const label = summary.title + ' · ' + labels[summary.status];
        const button = makeButton(label, async () => {
            render(await api('/baskets/' + summary.id));
            $('selected-title').focus();
        });
        if (selected?.basket.id === summary.id) button.setAttribute('aria-current', 'true');
        li.append(button);
        return li;
    });
    $('basket-list').replaceChildren(...entries);
    $('list-empty').hidden = entries.length > 0;
}

function itemEntry(item, basket, preview) {
    const li = document.createElement('li');
    li.className = 'item';
    const title = document.createElement('strong');
    title.textContent = item.title;
    const details = document.createElement('p');
    details.textContent = currency.format(item.amountKopecks / 100) + ' · Участников: ' + item.participantCount;
    li.append(title, details);
    if (preview || basket.status !== 'OPEN') return li;

    const route = '/baskets/' + basket.id + '/items/' + item.id + '/participants/';
    li.append(makeButton(item.joined ? 'Отказаться от товара' : 'Участвовать', async () => {
        render(await api(route + 'me', item.joined ? 'DELETE' : 'PUT'));
        tell(item.joined ? 'Вы отказались от товара.' : 'Вы участвуете в этой позиции.');
    }));
    if (basket.organizer && item.participantIds.some(id => id !== account.userId)) {
        const members = document.createElement('ul');
        members.className = 'member-list';
        for (const id of item.participantIds.filter(id => id !== account.userId)) {
            const member = document.createElement('li');
            const name = document.createElement('span');
            name.textContent = 'Участник ' + id.slice(0, 8);
            member.append(name, makeButton('Убрать с позиции', async () => {
                if (!window.confirm('Убрать участника с позиции «' + item.title + '»?')) return;
                render(await api(route + id, 'DELETE'));
                tell('Участник снят с позиции.');
            }));
            members.append(member);
        }
        li.append(members);
    }
    return li;
}

function setInvitePreview(preview) {
    $('workspace').classList.toggle('invite-preview', preview);
    $('collection').hidden = preview;
    $('invitation').hidden = !preview;
}

function render(details, preview = false) {
    const {basket, inviteCode, items} = details;
    setInvitePreview(preview);
    if (!preview) {
        selected = details;
        const index = summaries.findIndex(summary => summary.id === basket.id);
        if (index >= 0) summaries[index] = basket;
        else summaries.push(basket);
        setQuery('basket', basket.id);
        renderList();
    }
    $('basket-view').hidden = false;
    $('selected-title').textContent = basket.title;
    $('selected-status').textContent = preview ? labels[basket.status]
        : labels[basket.status] + ' · ' + (basket.organizer ? 'Организатор' : 'Участник');
    $('items').replaceChildren(...items.map(item => itemEntry(item, basket, preview)));
    $('items-empty').hidden = items.length > 0;
    const draftOwner = !preview && basket.organizer && basket.status === 'DRAFT';
    $('add-item').hidden = !draftOwner;
    $('open-basket').hidden = !draftOwner || items.length === 0;
    $('share').hidden = preview || !inviteCode;
    if (!preview && inviteCode) {
        const link = new URL('/baskets.html', location.origin);
        link.searchParams.set('invite', inviteCode);
        $('invite-link').value = link.href;
    }
}

function onSubmit(id, handler) {
    const form = $(id);
    const button = form.querySelector('button[type=submit]');
    form.addEventListener('submit', event => {
        event.preventDefault();
        action(button, () => handler(form))();
    });
}

onSubmit('create-basket', async form => {
    const title = $('basket-title').value.trim();
    if (!title) return tell('Введите название сбора.');
    render(await api('/baskets', 'POST', {title}));
    form.reset();
    $('selected-title').focus();
    tell('Черновик создан.');
});

onSubmit('add-item', async form => {
    const title = $('item-title').value.trim();
    const parts = /^(\d{1,11})(?:[.,](\d{1,2}))?$/.exec($('item-price').value.trim());
    if (!title || !parts) return tell('Введите название и цену, например 1200,50.');
    const amountKopecks = Number(parts[1]) * 100 + Number((parts[2] || '').padEnd(2, '0'));
    render(await api('/baskets/' + selected.basket.id + '/items', 'POST', {title, amountKopecks}));
    form.reset();
    $('item-title').focus();
    tell('Товар добавлен.');
});

$('open-basket').addEventListener('click', action($('open-basket'), async () => {
    render(await api('/baskets/' + selected.basket.id + '/open', 'PUT'));
    $('invite-link').focus();
    tell('Сбор открыт. Ссылку можно отправить участникам.');
}));

$('join').addEventListener('click', action($('join'), async () => {
    render(await api('/baskets/join', 'POST', {inviteCode: invite}));
    clearInvite();
    $('selected-title').focus();
    tell('Вы присоединились. Теперь выберите нужные товары.');
}, 'Приглашение недействительно или сбор недоступен.'));

$('dismiss').addEventListener('click', () => {
    if (busy) return;
    clearInvite();
    setInvitePreview(false);
    if (selected) render(selected);
    else {
        $('basket-view').hidden = true;
        setQuery('basket', null);
    }
    $('basket-title').focus();
});

$('copy-invite').addEventListener('click', async () => {
    const input = $('invite-link');
    try {
        await navigator.clipboard.writeText(input.value);
        tell('Ссылка скопирована.');
    } catch {
        input.focus();
        input.select();
        tell('Скопируйте выделенную ссылку.');
    }
});

async function start() {
    try {
        account = await api('/auth/email/session');
        summaries = await api('/baskets');
    } catch (error) {
        if (error.status === 401) login();
        else if (error.status === 404) tell('Сборы доступны в режиме PostgreSQL.');
        else tell('Не удалось загрузить сборы. Обновите страницу.');
        return;
    }
    tell('');
    renderList();
    $('workspace').hidden = false;
    if (invite) {
        if (uuid.test(invite)) {
            await action(null, async () => {
                const details = await api('/baskets/invitations/' + invite);
                render(details, true);
                $('selected-title').focus();
            }, 'Приглашение недействительно или сбор недоступен.')();
            return;
        }
        clearInvite();
        tell('Приглашение недействительно.');
    }

    const basketId = page.searchParams.get('basket');
    if (basketId) {
        if (uuid.test(basketId)) {
            await action(null, async () => render(await api('/baskets/' + basketId)))();
        } else {
            setQuery('basket', null);
        }
    }
}

start();
