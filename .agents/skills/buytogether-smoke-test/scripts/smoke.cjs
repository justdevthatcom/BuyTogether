const assert = require('node:assert/strict');
const {randomUUID} = require('node:crypto');
const path = require('node:path');
const {setTimeout: delay} = require('node:timers/promises');

function loopbackOrigin(value) {
    const url = new URL(value);
    assert.ok(['http:', 'https:'].includes(url.protocol));
    assert.ok(['127.0.0.1', 'localhost', '[::1]'].includes(url.hostname), 'Use a local test instance');
    assert.ok(!url.username && !url.password && url.pathname === '/' && !url.search && !url.hash);
    return url.origin;
}

async function mailCode(mailpit, address) {
    const message = new URL('/view/latest.txt', mailpit);
    message.searchParams.set('query', 'to:' + address);
    const deadline = Date.now() + 20000;
    while (Date.now() < deadline) {
        const response = await fetch(message, {signal: AbortSignal.timeout(5000)});
        if (response.ok) {
            const match = /code:\s*([0-9]{6})\b/i.exec(await response.text());
            assert.ok(match, 'The test email has no six-digit code');
            return match[1];
        }
        assert.equal(response.status, 404, 'Mailpit could not return the message');
        await delay(350);
    }
    throw new Error('No message reached Mailpit');
}

async function signIn(page, mailpit) {
    await page.waitForURL(/\/login\.html(?:\?|$)/);
    const address = 'smoke-' + randomUUID() + '@example.test';
    await page.locator('#email').fill(address);
    const [sent] = await Promise.all([
        page.waitForResponse(response => response.url().endsWith('/api/auth/email/code')),
        page.locator('#request button[type=submit]').click()
    ]);
    assert.equal(sent.status(), 202, 'The application rejected the code request');
    await page.locator('#code').fill(await mailCode(mailpit, address));
    await page.locator('#verify button[type=submit]').click();
    await page.waitForURL(/\/baskets\.html(?:\?|$)/);
    await page.locator('#workspace').waitFor();
}

let stage = 'configuration';

async function main() {
    assert.equal(process.argv.length, 4, 'Usage: node smoke.cjs APP_ORIGIN MAILPIT_ORIGIN');
    const app = loopbackOrigin(process.argv[2]);
    const mailpit = loopbackOrigin(process.argv[3]);
    const {chromium} = require(path.resolve(__dirname,
        '../../../../build/buytogether-smoke/node_modules/playwright-core'));
    const options = process.env.BUYTOGETHER_CHROME_PATH
        ? {executablePath: process.env.BUYTOGETHER_CHROME_PATH} : {channel: 'chrome'};
    const browser = await chromium.launch(options);

    try {
        const owner = await browser.newPage({viewport: {width: 390, height: 844}});
        const guest = await browser.newPage({viewport: {width: 390, height: 844}});
        const title = 'Smoke ' + randomUUID().slice(0, 8);

        stage = 'organizer email login';
        await owner.goto(app + '/baskets.html');
        await signIn(owner, mailpit);

        stage = 'create and open a basket';
        await owner.locator('#basket-title').fill(title);
        await owner.locator('#create-basket button[type=submit]').click();
        await owner.locator('#selected-title').waitFor();
        assert.equal(await owner.locator('#selected-title').textContent(), title);
        await owner.locator('#item-title').fill('Test coffee');
        await owner.locator('#item-price').fill('1200,50');
        await owner.locator('#add-item button').click();
        await owner.locator('#open-basket').click();
        await owner.locator('#invite-link').waitFor();
        const invite = new URL(await owner.locator('#invite-link').inputValue());
        assert.equal(invite.origin, app);
        const inviteCode = invite.searchParams.get('invite');
        assert.ok(inviteCode, 'No invitation was generated');

        stage = 'new participant returns to invitation after email login';
        await guest.goto(invite.href);
        await guest.waitForURL(/\/login\.html(?:\?|$)/);
        assert.equal(new URL(guest.url()).searchParams.get('invite'), inviteCode);
        await signIn(guest, mailpit);
        await guest.locator('#invitation').waitFor();
        assert.equal(await guest.locator('#selected-title').textContent(), title);
        assert.equal(await guest.locator('.item strong').textContent(), 'Test coffee');
        assert.equal(await guest.locator('.item button').count(), 0);
        const beforeJoin = await guest.request.get(app + '/api/baskets');
        assert.equal(beforeJoin.status(), 200);
        assert.deepEqual(await beforeJoin.json(), []);

        stage = 'join, select an item and verify organizer visibility';
        await guest.locator('#join').click();
        await guest.locator('.item button').click();
        await guest.waitForFunction(() => document.querySelector('.item p')?.textContent.endsWith('1'));
        assert.equal(new URL(guest.url()).searchParams.get('invite'), null);
        const memberUrl = guest.url();
        const basketId = new URL(memberUrl).searchParams.get('basket');
        assert.ok(basketId);
        assert.equal((await guest.request.put(app + '/api/baskets/' + basketId + '/open')).status(), 403);
        await guest.reload();
        await guest.waitForFunction(() => document.querySelector('.item p')?.textContent.endsWith('1'));
        await owner.reload();
        await owner.locator('.member-list button').waitFor();
        console.log('PASS: email login, invitation preview, participation and organizer permissions');
    } finally {
        await browser.close();
    }
}

main().catch(error => {
    console.error('FAIL [' + stage + ']: ' + error.message.replace(/\b[0-9]{6}\b/g, '[redacted]'));
    process.exitCode = 1;
});
