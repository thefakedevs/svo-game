// njs filter for the GML hasJoined response. Only the outer UUID format differs.
function headers(r) {
    if (r.status === 200) {
        delete r.headersOut['Content-Length'];
        r.headersOut['Cache-Control'] = 'no-store';
    }
}

function body(r, data, flags) {
    if (r.status !== 200 || r.variables.svo_passthrough === '1') {
        r.sendBuffer(data, flags);
        return;
    }
    const input = (r.variables.svo_profile || '') + data;
    if (input.length > 65536) {
        r.variables.svo_passthrough = '1';
        r.variables.svo_profile = '';
        r.sendBuffer(input, flags);
        return;
    }
    if (!flags.last) {
        r.variables.svo_profile = input;
        return;
    }
    r.variables.svo_profile = '';
    let output = input;
    try {
        const profile = JSON.parse(input);
        if (profile && typeof profile.id === 'string' &&
            /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i.test(profile.id) &&
            typeof profile.name === 'string' && Array.isArray(profile.properties)) {
            profile.id = profile.id.replace(/-/g, '');
            output = JSON.stringify(profile);
        }
    } catch (e) {
        // Preserve the upstream response on an unexpected body.
    }
    r.sendBuffer(output, flags);
}

export default {headers, body};
