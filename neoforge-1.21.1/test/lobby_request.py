"""Send one trusted lobby request to an isolated loopback Redis. Requires Python 3.11+."""
import argparse
import json
import socket
import time
import uuid


def send(sock, *args):
    fields = [str(arg).encode("utf-8") for arg in args]
    frame = f"*{len(fields)}\r\n".encode()
    for data in fields:
        frame += f"${len(data)}\r\n".encode() + data + b"\r\n"
    sock.sendall(frame)


def receive(reader):
    line = reader.readline()
    if not line.endswith(b"\r\n"):
        raise ConnectionError("Redis disconnected")
    kind, body = line[:1], line[1:-2]
    if kind == b":":
        return int(body)
    if kind == b"*":
        return [receive(reader) for _ in range(int(body))]
    if kind == b"$":
        data = reader.read(int(body))
        if reader.read(2) != b"\r\n":
            raise ConnectionError("Truncated Redis response")
        return data.decode("utf-8")
    raise ConnectionError(line.decode("utf-8", errors="replace").strip())


def request(port, player_id, action="STATUS", *, timeout=10.0, **params):
    payload = dict(requestId=str(uuid.uuid4()), playerId=str(uuid.UUID(str(player_id))),
                   action=action, issuedAtMs=time.time_ns() // 1_000_000, **params)
    topic = "svo:lobby:v1:response:" + payload["requestId"]
    endpoint = ("127.0.0.1", port)
    with socket.create_connection(endpoint, timeout) as subscriber, subscriber.makefile("rb") as reader:
        # Wait for SUBSCRIBE before publishing to avoid losing an immediate reply.
        send(subscriber, "SUBSCRIBE", topic)
        if receive(reader) != ["subscribe", topic, 1]:
            raise ConnectionError("Could not subscribe to the lobby response")
        with socket.create_connection(endpoint, timeout) as publisher, publisher.makefile("rb") as reply:
            send(publisher, "PUBLISH", "svo:lobby:v1:request", json.dumps(payload))
            if receive(reply) != 1:
                raise ConnectionError("Expected one Velocity lobby subscriber")
        event, channel, data = receive(reader)
        result = json.loads(data)
        if event != "message" or channel != topic or result["requestId"] != payload["requestId"]:
            raise ConnectionError("Unexpected lobby response")
        return result


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--port", type=int, required=True, help="Local Redis test port")
    parser.add_argument("--timeout", type=float, default=10.0, help="Socket timeout in seconds")
    parser.add_argument("player", type=uuid.UUID, help="Connected player's UUID")
    action = parser.add_mutually_exclusive_group()
    action.add_argument("--ready", choices=["yes", "no"])
    action.add_argument("--vote", nargs=2, metavar=("VOTING_ID", "PRESET"))
    action.add_argument("--join", type=uuid.UUID, metavar="MATCH_ID")
    parser.add_argument("--team", help="Optional team from joinableTeams for --join")
    args = parser.parse_args()
    if args.team and not args.join:
        parser.error("--team requires --join")
    params = {}
    if args.ready:
        params.update(action="READY", ready=args.ready == "yes")
    elif args.vote:
        params.update(action="VOTE", votingId=str(uuid.UUID(args.vote[0])), preset=args.vote[1])
    elif args.join:
        params.update(action="JOIN", matchId=str(args.join))
        if args.team:
            params["team"] = args.team
    response = request(args.port, args.player, timeout=args.timeout, **params)
    print(json.dumps(response, ensure_ascii=False, indent=2))
    return 0 if response["success"] else 1


if __name__ == "__main__":
    raise SystemExit(main())
