import assert from 'node:assert/strict'
import { readFile } from 'node:fs/promises'
const source = await readFile(new URL('../deploy/svo-authlib.js', import.meta.url))
const filter = (await import('data:text/javascript;base64,' + source.toString('base64'))).default

function run(status, text, cuts = []) {
    let output = ''
    const r = {
        status, variables: {}, headersOut: { 'Content-Length': String(text.length) },
        sendBuffer(data, flags) { output += data }
    }
    filter.headers(r)
    if (status === 200) {
        assert.equal(r.headersOut['Cache-Control'], 'no-store')
        assert.equal(r.headersOut['Content-Length'], undefined)
    } else assert.equal(r.headersOut['Content-Length'], String(text.length))
    let previous = 0
    for (const cut of cuts) {
        filter.body(r, text.slice(previous, cut), { last: false })
        previous = cut
    }
    filter.body(r, text.slice(previous), { last: true })
    return output
}

const id = '00112233-4455-6677-8899-aabbccddeeff'
const profile = { id, name: 'SvoTest', properties: [
    { name: 'textures', value: 'e30=', signature: 'existing-signature' },
    { name: 'other', id }
] }
const raw = JSON.stringify(profile)
const expected = { ...profile, id: '00112233445566778899aabbccddeeff' }
for (let i = 0; i <= raw.length; i++) {
    assert.deepEqual(JSON.parse(run(200, raw, [i])), expected)
}
for (const status of [204, 400, 401, 403, 404, 429, 500, 502]) {
    assert.equal(run(status, raw, [3, 10]), raw)
}
for (const body of [
    '', 'null', 'not json', JSON.stringify(expected, null, 2),
    JSON.stringify({ ...profile, id: 'invalid' }), JSON.stringify({ id }),
    JSON.stringify({ ...profile, name: 'x'.repeat(70000) })
]) assert.equal(run(200, body, [3, 9, 65540]), body)
console.log('PASS hasJoined UUID, all split points, unchanged signed properties, invalid bodies and error responses')
