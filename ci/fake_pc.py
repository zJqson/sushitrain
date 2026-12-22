"""A pretend PC for the simulator test: speaks the lightsync side of the phone protocol and records every frame with its arrival time."""
import base64
import json
import socket
import struct
import sys
import time

out, seconds = sys.argv[1], float(sys.argv[2])
srv = socket.socket(socket.AF_INET, socket.SOCK_STREAM)
srv.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
srv.bind(("127.0.0.1", 21329))
srv.listen(4)
srv.settimeout(1.0)
end = time.time() + seconds
with open(out, "w") as f:
    while time.time() < end:
        try:
            c, _ = srv.accept()
        except socket.timeout:
            continue
        c.settimeout(1.0)
        buf = b""
        hello = None
        while time.time() < end:
            try:
                data = c.recv(65536)
            except socket.timeout:
                continue
            except OSError:
                break
            if not data:
                break
            buf += data
            if hello is None:
                if b"\n" not in buf:
                    continue
                line, buf = buf.split(b"\n", 1)
                hello = json.loads(line)
                f.write(json.dumps({"t": time.time(), "type": "H", "hello": hello}) + "\n")
                if hello.get("token") != "citest":
                    break
                c.sendall(b'{"delay_bt_ms":0,"delay_speaker_ms":0,"delay_wired_ms":0,"rate_hz":30}\n')
            while len(buf) >= 3:
                kind, n = chr(buf[0]), struct.unpack(">H", buf[1:3])[0]
                if len(buf) < 3 + n:
                    break
                payload, buf = buf[3:3 + n], buf[3 + n:]
                f.write(json.dumps({"t": time.time(), "type": kind, "b64": base64.b64encode(payload).decode()}) + "\n")
            f.flush()
        c.close()
        f.write(json.dumps({"t": time.time(), "type": "X"}) + "\n")
        f.flush()
