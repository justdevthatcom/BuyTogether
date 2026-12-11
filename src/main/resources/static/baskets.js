'use strict';

const $ = id => document.getElementById(id);
const page = new URL(location.href);
const uuid = /^[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}$/i;
let invite = page.searchParams.get('invite');
let selected = null;
let iconSelection = Promise.resolve(null);
let account = null;
let summaries = [];
let busy = false;
let liveBasket = null;

const labels = {
    DRAFT: 'Черновик',
    OPEN: 'Идёт регистрация',
    REGISTRATION_CLOSED: 'Регистрация окончена',
    PAID: 'Оплачен',
    COMPLETED: 'Завершён'
};
const statusActions = {
    OPEN: 'Открыть регистрацию',
    REGISTRATION_CLOSED: 'Окончить регистрацию',
    PAID: 'Отметить как оплаченный',
    COMPLETED: 'Завершить сбор'
};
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
            else if (error.status === 409) {
                if (selected) {
                    const latest = await api('/baskets/' + selected.basket.id).catch(() => null);
                    if (latest && latest.basket.status !== selected.basket.status) render(latest);
                }
                tell('Действие недоступно в текущем состоянии сбора.');
            }
            else tell('Не удалось выполнить действие. Попробуйте ещё раз.');
        } finally {
            if (button?.isConnected) button.disabled = false;
            busy = false;
            if (liveBasket) refreshLiveBasket(liveBasket);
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

function basketIcon(png) {
    if (!png) {
        const icon = document.createElement('span');
        icon.className = 'basket-icon basket-icon-default';
        icon.setAttribute('aria-hidden', 'true');
        return icon;
    }
    const image = document.createElement('img');
    image.className = 'basket-icon';
    image.alt = '';
    image.src = 'data:image/png;base64,' + png;
    return image;
}

function renderList() {
    const entries = summaries.map(summary => {
        const li = document.createElement('li');
        const label = summary.title + ' · ' + labels[summary.status];
        const button = makeButton(label, async () => {
            render(await api('/baskets/' + summary.id));
            $('selected-title').focus();
        });
        const title = document.createElement('span');
        title.textContent = label;
        button.replaceChildren(basketIcon(summary.iconPng), title);
        button.title = label;
        if (selected?.basket.id === summary.id) button.setAttribute('aria-current', 'true');
        li.append(button);
        return li;
    });
    const list = $('basket-list');
    const scrollTop = list.scrollTop;
    list.replaceChildren(...entries);
    list.scrollTop = scrollTop;
    $('list-empty').hidden = entries.length > 0;
}

function itemData(title, price) {
    const name = title.trim();
    const parts = /^(\d{1,11})(?:[.,](\d{1,2}))?$/.exec(price.trim());
    if (!name || !parts) {
        tell('Введите название и цену, например 1200,50.');
        return null;
    }
    const amountKopecks = Number(parts[1]) * 100 + Number((parts[2] || '').padEnd(2, '0'));
    return {title: name, amountKopecks};
}

function editorField(form, caption, value, maxLength) {
    const label = document.createElement('label');
    label.textContent = caption;
    const input = document.createElement('input');
    input.value = value;
    input.maxLength = maxLength;
    input.required = true;
    label.append(input);
    form.append(label);
    return input;
}

function editItem(container, item, route, editButton) {
    const existing = container.querySelector('.item-editor input');
    if (existing) {
        existing.focus();
        return;
    }
    const form = document.createElement('form');
    form.className = 'item-editor';
    const title = editorField(form, 'Название товара', item.title, 120);
    const price = editorField(form, 'Цена в рублях',
        (item.amountKopecks / 100).toFixed(2).replace('.', ','), 14);
    price.inputMode = 'decimal';
    const controls = document.createElement('div');
    controls.className = 'actions';
    const save = document.createElement('button');
    save.type = 'submit';
    save.textContent = 'Сохранить';
    controls.append(save, makeButton('Отмена', () => {
        form.remove();
        editButton.focus();
    }));
    form.append(controls);
    bindSubmit(form, async () => {
        const data = itemData(title.value, price.value);
        if (!data) return;
        render(await api(route, 'PUT', data));
        $('selected-title').focus();
        tell('Позиция обновлена.');
    });
    container.append(form);
    title.focus();
}

function participantLabel(id, names) {
    return names?.[id] || 'Участник ' + id.slice(0, 8);
}

function itemEntry(item, basket, preview, participantNames) {
    const li = document.createElement('li');
    li.className = 'item';
    const title = document.createElement('strong');
    title.textContent = item.title;
    const details = document.createElement('p');
    details.textContent = currency.format(item.amountKopecks / 100) + ' · Участников: ' + item.participantCount;
    li.append(title, details);
    if (!preview && item.myShareKopecks != null) {
        const share = document.createElement('p');
        share.className = 'item-share';
        share.textContent = 'Ваша доля: ' + currency.format(item.myShareKopecks / 100);
        li.append(share);
    }
    const itemRoute = '/baskets/' + basket.id + '/items/' + item.id;
    if (!preview && basket.organizer && ['DRAFT', 'OPEN'].includes(basket.status)) {
        const controls = document.createElement('div');
        controls.className = 'actions';
        const edit = makeButton('Редактировать', () => editItem(li, item, itemRoute, edit));
        const remove = makeButton('Удалить позицию', async () => {
            const warning = item.participantCount > 0 ? ' Записи участников на этот товар будут удалены.' : '';
            if (!window.confirm('Удалить позицию «' + item.title + '»?' + warning)) return;
            render(await api(itemRoute, 'DELETE'));
            $('selected-title').focus();
            tell('Позиция удалена.');
        });
        remove.classList.add('danger');
        controls.append(edit, remove);
        li.append(controls);
    }
    if (preview) return li;

    const route = itemRoute + '/participants/';
    const registrationOpen = basket.status === 'OPEN';
    if (registrationOpen) {
        li.append(makeButton(item.joined ? 'Отказаться от товара' : 'Участвовать', async () => {
            render(await api(route + 'me', item.joined ? 'DELETE' : 'PUT'));
            tell(item.joined ? 'Вы отказались от товара.' : 'Вы участвуете в этой позиции.');
        }));
    }
    if (basket.organizer && item.participantIds.length > 0) {
        const members = document.createElement('ul');
        members.className = 'member-list';
        for (const id of item.participantIds) {
            const member = document.createElement('li');
            const name = document.createElement('span');
            name.textContent = participantLabel(id, participantNames);
            member.append(name);
            if (registrationOpen && id !== account.userId) {
                member.append(makeButton('Убрать с позиции', async () => {
                    if (!window.confirm('Убрать участника с позиции «' + item.title + '»?')) return;
                    render(await api(route + id, 'DELETE'));
                    tell('Участник снят с позиции.');
                }));
            }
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

function renderShares(details, preview) {
    const {basket, myTotalKopecks, participantShares, participantNames} = details;
    const visible = !preview && basket.status !== 'DRAFT';
    const rows = visible && basket.organizer ? participantShares.map(share => {
        const row = document.createElement('li');
        const user = document.createElement('span');
        user.textContent = participantLabel(share.userId, participantNames);
        const amount = document.createElement('strong');
        amount.textContent = currency.format(share.amountKopecks / 100);
        row.append(user, amount);
        return row;
    }) : [];
    $('share-summary').hidden = !visible;
    $('my-total-share').textContent = currency.format(myTotalKopecks / 100);
    $('participant-breakdown').hidden = rows.length === 0;
    $('participant-shares').replaceChildren(...rows);
}

function renderTransfers(details, preview) {
    const transfers = preview ? [] : (details.transfers ?? []);
    const labels = {PENDING: 'Ожидает перевода', SENT: 'Отмечен как отправленный', RECEIVED: 'Получен'};
    const rows = transfers.map(transfer => {
        const incoming = transfer.recipientId === account.userId;
        const row = document.createElement('li');
        const title = document.createElement('strong');
        title.textContent = incoming
            ? 'От: ' + (transfer.payerName || participantLabel(transfer.payerId))
            : 'Кому: ' + (transfer.recipientName || 'организатору');
        const state = document.createElement('p');
        state.textContent = currency.format(transfer.amountKopecks / 100) + ' · ' + labels[transfer.status];
        row.append(title, state);
        const actions = incoming ? {
            SENT: ['Подтвердить получение', 'received', 'PUT', 'Поступление подтверждено.'],
            RECEIVED: ['Удалить отметку о получении', 'received', 'DELETE', 'Отметка о получении удалена.']
        } : {
            PENDING: ['Я перевёл', 'sent', 'PUT', 'Перевод отмечен как отправленный.'],
            SENT: ['Удалить отметку о переводе', 'sent', 'DELETE', 'Отметка о переводе удалена.']
        };
        const transferAction = actions[transfer.status];
        if (transferAction) {
            const [label, endpoint, method, message] = transferAction;
            row.append(makeButton(label, async () => {
                const route = '/baskets/' + details.basket.id + '/transfers/' + transfer.payerId;
                render(await api(route + '/' + endpoint, method));
                $('transfers-title').focus();
                tell(message);
            }));
        }
        return row;
    });
    $('basket-transfers').hidden = !rows.length;
    $('transfer-list').replaceChildren(...rows);
}

function watchBasket(id) {
    if (liveBasket?.id === id || (!liveBasket && id === null)) return;
    liveBasket?.source.close();
    liveBasket = null;
    $('live-notice').textContent = '';
    if (!id) return;

    const source = new EventSource('/api/baskets/' + id + '/events');
    const watch = {id, source, pending: false, refreshing: false};
    liveBasket = watch;
    const queueRefresh = () => {
        watch.pending = true;
        refreshLiveBasket(watch);
    };
    source.addEventListener('open', queueRefresh);
    source.addEventListener('status-updated', queueRefresh);
    source.addEventListener('transfers-updated', queueRefresh);
    const onBasketChange = event => {
        if (liveBasket !== watch) return;
        const item = selected.items.find(entry => entry.id === event.data);
        const position = item ? 'позиция «' + item.title + '»' : 'позиция в сборе';
        const message = {
            'member-joined': 'Новый участник присоединился к сбору.',
            'participant-joined': 'Участник записался на ' + (item ? '«' + item.title + '»' : 'товар') + '.',
            'participant-left': 'Участник снят с позиции' + (item ? ' «' + item.title + '»' : '') + '.',
            'item-added': 'В сбор добавлен товар.',
            'item-updated': 'Обновлена ' + position + '.'
        }[event.type];
        $('live-notice').replaceChildren(document.createTextNode(message));
        queueRefresh();
    };
    for (const event of ['member-joined', 'participant-joined', 'participant-left', 'item-added', 'item-updated']) {
        source.addEventListener(event, onBasketChange);
    }
}

async function refreshLiveBasket(watch) {
    if (liveBasket !== watch || !watch.pending || watch.refreshing || busy
            || document.querySelector('.item-editor')) return;
    watch.pending = false;
    watch.refreshing = true;
    try {
        const details = await api('/baskets/' + watch.id);
        if (liveBasket !== watch) return;
        if (busy || document.querySelector('.item-editor')) {
            watch.pending = true;
            return;
        }
        render(details);
    } catch (error) {
        if (liveBasket !== watch) return;
        if (error.status === 401) {
            watchBasket(null);
            login();
        }
    } finally {
        watch.refreshing = false;
        if (watch.pending) refreshLiveBasket(watch);
    }
}

function render(details, preview = false) {
    const {basket, inviteCode, items, nextStatus, participantNames} = details;
    setInvitePreview(preview);
    if (!preview) {
        selected = details;
        const index = summaries.findIndex(summary => summary.id === basket.id);
        if (index >= 0) summaries[index] = basket;
        else summaries.unshift(basket);
        setQuery('basket', basket.id);
        renderList();
    }
    $('basket-view').hidden = false;
    $('selected-title-text').textContent = basket.title;
    $('selected-icon').replaceChildren(basketIcon(basket.iconPng));
    $('selected-status').textContent = preview ? labels[basket.status]
        : labels[basket.status] + ' · ' + (basket.organizer ? 'Организатор' : 'Участник');
    $('items').replaceChildren(...items.map(item => itemEntry(item, basket, preview, participantNames)));
    $('items-empty').hidden = items.length > 0;
    renderShares(details, preview);
    renderTransfers(details, preview);
    watchBasket(!preview && basket.status !== 'DRAFT' ? basket.id : null);
    const draftOwner = !preview && basket.organizer && basket.status === 'DRAFT';
    $('add-item').hidden = preview || !basket.organizer || !['DRAFT', 'OPEN'].includes(basket.status);
    const nextButton = $('open-basket');
    nextButton.hidden = preview || !nextStatus || (draftOwner && items.length === 0);
    nextButton.textContent = statusActions[nextStatus] ?? '';
    if (preview || !inviteCode) $('invite-link').value = '';
    $('share').hidden = preview || !inviteCode;
    if (!preview && inviteCode) {
        const link = new URL('/baskets.html', location.origin);
        link.searchParams.set('invite', inviteCode);
        $('invite-link').value = link.href;
    }
}

function bindSubmit(form, handler) {
    const button = form.querySelector('button[type=submit]');
    form.addEventListener('submit', event => {
        event.preventDefault();
        action(button, () => handler(form))();
    });
}

function basketAddress(value) {
    let candidate;
    try {
        candidate = new URL(value.trim(), page);
    } catch {
        return null;
    }
    const localHosts = ['localhost', '127.0.0.1', '[::1]'];
    const sameLocalServer = localHosts.includes(page.hostname) && localHosts.includes(candidate.hostname)
        && candidate.protocol === page.protocol && candidate.port === page.port;
    if ((candidate.origin !== page.origin && !sameLocalServer)
            || candidate.pathname !== '/baskets.html' || candidate.username || candidate.password) return null;

    const key = candidate.searchParams.has('invite') ? 'invite' : 'basket';
    const id = candidate.searchParams.get(key);
    if (!id || !uuid.test(id)) return null;
    const target = new URL('/baskets.html', page.origin);
    target.searchParams.set(key, id);
    return target;
}

bindSubmit($('open-basket-link'), () => {
    const field = $('basket-address');
    const target = basketAddress(field.value);
    if (!target) {
        tell('Вставьте действительную ссылку на сбор из этого приложения.');
        field.focus();
        return;
    }
    location.assign(target);
});

async function thumbnail(file) {
    if (file.size > 12 * 1024 * 1024) throw new Error('Image exceeds 12 MiB');
    const url = URL.createObjectURL(file);
    try {
        const image = new Image();
        image.src = url;
        await image.decode();
        const size = Math.min(image.naturalWidth, image.naturalHeight);
        if (!size) throw new Error('Empty image');

        const canvas = document.createElement('canvas');
        canvas.width = canvas.height = 64;
        canvas.getContext('2d').drawImage(image,
            (image.naturalWidth - size) / 2, (image.naturalHeight - size) / 2, size, size,
            0, 0, canvas.width, canvas.height);
        return canvas.toDataURL('image/png').split(',')[1];
    } finally {
        URL.revokeObjectURL(url);
    }
}

function showIconPreview(png) {
    $('basket-icon-preview').replaceChildren(basketIcon(png));
    $('reset-basket-icon').hidden = !png;
}

function resetIcon() {
    $('basket-icon-file').value = '';
    iconSelection = Promise.resolve(null);
    showIconPreview(null);
}

function selectIcon(image, errorMessage) {
    const selection = image.catch(() => {
        if (iconSelection === selection) {
            resetIcon();
            tell(errorMessage);
        }
        throw new Error(errorMessage);
    });
    iconSelection = selection;
    return selection.then(png => {
        if (iconSelection === selection) showIconPreview(png);
    }, () => {});
}

$('choose-basket-icon-file').addEventListener('click', () => $('basket-icon-file').click());
$('basket-icon-file').addEventListener('change', event => {
    const file = event.target.files[0];
    if (!file) return resetIcon();
    selectIcon(thumbnail(file), 'Не удалось открыть изображение. Выберите картинку размером до 12 МБ.');
});

const presetIcons = [
    ['gradient-flower', 'Розово-голубой цветок'],
    ['blue-sun', 'Голубое солнце'],
    ['five-petals', 'Пять лепестков'],
    ['black-sun', 'Чёрное солнце'],
    ['blue-gold', 'Сине-золотое переплетение'],
    ['turquoise-star', 'Бирюзовая звезда'],
    ['violet-flower', 'Фиолетовый цветок'],
    ['interlocking-rings', 'Пересекающиеся кольца'],
    ['green-leaves', 'Зелёные листья'],
    ['amber-flower', 'Янтарный цветок'],
    ['house', 'Домик'],
    ['watercolor', 'Акварельная мандала']
];

const iconGallery = $('basket-icon-gallery');
for (const [name, label] of presetIcons) {
    const url = '/basket-icons/' + name + '.png';
    const button = document.createElement('button');
    button.type = 'button';
    button.className = 'secondary';
    button.title = label;
    const image = new Image();
    image.src = url;
    image.alt = label;
    button.append(image);
    button.addEventListener('click', () => {
        $('basket-icon-file').value = '';
        iconGallery.close();
        selectIcon(fetch(url).then(response => {
            if (!response.ok) throw new Error('Icon unavailable');
            return response.blob();
        }).then(thumbnail), 'Не удалось загрузить иконку из списка.');
    });
    $('basket-icon-options').append(button);
}
$('open-icon-gallery').addEventListener('click', () => iconGallery.showModal());

$('reset-basket-icon').addEventListener('click', resetIcon);
showIconPreview(null);

bindSubmit($('create-basket'), async form => {
    const title = $('basket-title').value.trim();
    if (!title) return tell('Введите название сбора.');
    const iconPng = await iconSelection;
    render(await api('/baskets', 'POST', {title, iconPng}));
    $('basket-list').scrollTop = 0;
    form.reset();
    resetIcon();
    $('selected-title').focus();
    tell('Черновик создан.');
});

bindSubmit($('add-item'), async form => {
    const data = itemData($('item-title').value, $('item-price').value);
    if (!data) return;
    render(await api('/baskets/' + selected.basket.id + '/items', 'POST', data));
    form.reset();
    $('item-title').focus();
    tell('Товар добавлен.');
});

$('open-basket').addEventListener('click', action($('open-basket'), async () => {
    const {basket, nextStatus} = selected;
    if (nextStatus === 'REGISTRATION_CLOSED'
            && !window.confirm('Окончить регистрацию? Участники больше не смогут присоединяться или менять выбранные товары.')) return;
    render(await api('/baskets/' + basket.id + '/status', 'PUT', {status: nextStatus}));
    if (nextStatus === 'OPEN') $('invite-link').focus();
    else $('selected-title').focus();
    tell(nextStatus === 'OPEN' ? 'Регистрация открыта. Ссылку можно отправить участникам.'
        : 'Новый статус: ' + labels[nextStatus] + '.');
}));

$('join').addEventListener('click', action($('join'), async () => {
    const details = await api('/baskets/join', 'POST', {inviteCode: invite});
    summaries = await api('/baskets');
    render(details);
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
        $('account-name').textContent = account.displayName ?? '';
        $('account-name').hidden = !account.displayName;
        $('account-email').textContent = account.email;
        $('account-email').hidden = !account.email;
        summaries = await api('/baskets');
    } catch (error) {
        if (error.status === 401) login();
        else if (error.status === 404) tell('Сборы доступны в режиме PostgreSQL.');
        else tell('Не удалось загрузить сборы. Обновите страницу.');
        return;
    }
    tell('');
    renderList();
    $('open-basket-link').hidden = false;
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
