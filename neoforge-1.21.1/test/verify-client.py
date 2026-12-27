from http.server import BaseHTTPRequestHandler, HTTPServer
from pathlib import Path
import json, re, threading, subprocess, uuid, sys

root = Path(__file__).resolve().parents[1]
trigger = '-Trigger' in sys.argv
demo = root / ('build/demo-trigger' if trigger else 'build/demo-bounds')
if '-Variant' in sys.argv:
    variant = sys.argv[sys.argv.index('-Variant') + 1]
    if not re.fullmatch(r'[a-z0-9][a-z0-9_-]{0,40}', variant):
        raise ValueError('Invalid variant')
    demo = demo.with_name(demo.name + '-' + variant)
config = demo / 'config'
config.mkdir(exist_ok=True, parents=True)
uploads = []

class Receiver(BaseHTTPRequestHandler):
    def do_POST(self):
        assert self.headers["Authorization"] == "probe-secret"
        assert self.headers["Content-Type"] == "application/x-ndjson"
        key = str(uuid.UUID(self.path.split('/')[-1]))
        assert self.path == f'/api/metrics/timeline/{key}'
        raw = self.rfile.read(int(self.headers['Content-Length']))
        assert raw == (demo / 'svogame_metrics' / key / 'timeline.ndjson').read_bytes()
        uploads.append([json.loads(line) for line in raw.splitlines()])
        self.send_response(201)
        self.end_headers()

with HTTPServer(('127.0.0.1',0), Receiver) as receiver:
    threading.Thread(target=receiver.serve_forever, daemon=True).start()
    (config/'metrics-common.toml').write_text(f'apiUrl = "http://127.0.0.1:{receiver.server_port}/api/metrics"\napiSecret = "probe-secret"\n')
    try:
        subprocess.run(['pwsh','-NoProfile','-File',str(root/'test/run-demo.ps1'),*sys.argv[1:]],check=True)
    finally:
        receiver.shutdown()
assert len(uploads)==1
kinds = [event["type"] for event in uploads[0]]
print("Received events:",kinds)
assert kinds.count('game_started')==1 and kinds.count('game_ended')==1
movements = [(e['reason'], e['amountDelta'], e['balanceAfter']) for e in uploads[0] if e['type']=='money_movement']
if trigger:
    events = uploads[0]
    assert events[0]['modeId'] == 'trigger'
    result = next(e for e in events if e['type']=='game_ended')
    assert result['winningTeam'] == 'green' and result['scores']['green']==15 and result['reason']=='limit', result
    player = next(e for e in events if e['type']=='player_joined' and e['nickname']=='SvoPackDemo')
    times = [e for e in events if e['type']=='trigger_presence'][-1]['players'][player['playerId']]
    assert times['blue']['triggerTicks']>=400 and times['blue']['outerTicks']>=100 and times['green']['triggerTicks']>=450, times
    assert ('teamkill_penalty',-20000,-20000) in movements
    assert ('teamkill_compensation',20000,20000) in movements
    assert ('frag_reward',30000,10000) in movements
    assert ('trigger_reward',2000,12000) in movements and ('trigger_area_reward',200,12200) in movements, movements
    assert not any(e[0]=='zone_reward' for e in movements)
    print("PASS trigger timeline, scores, team switch, separate balances and local upload", times)
    sys.exit(0)
assert movements == [('frag_reward',30000,30000),('zone_reward',25000,55000),('shop_purchase',-1000,54000)], movements
assert kinds.count('player_death') == 3
assert {e['nickname']: e['team'] for e in uploads[0] if e['type']=='player_joined'} == {
    'SvoPackDemo':'Attack', 'AllyProbe':'Attack', 'EnemyProbe':'Defense'
}
print("PASS timeline and local upload")
