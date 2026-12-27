"""Spielt für betrieb.sh einen PC mit LLM. Läuft im Image der Websuche, das bringt Python mit.

    llm                 antwortet wie ein LLM-Server auf Port 8080
    netzwerkkarte MAC   endet, sobald das Wecksignal für diese MAC-Adresse ankommt
"""

import json
import socket
import sys
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

ANTWORT = "Vom geweckten PC."


class Llm(BaseHTTPRequestHandler):
    def antworte(self, art, inhalt):
        self.send_response(200)
        self.send_header("Content-Type", art)
        self.send_header("Content-Length", str(len(inhalt)))
        self.end_headers()
        self.wfile.write(inhalt)

    def do_GET(self):
        modell = {"id": "probe", "object": "model", "created": 0, "owned_by": "x"}
        self.antworte("application/json", json.dumps({"object": "list", "data": [modell]}).encode())

    def do_POST(self):
        anfrage = json.loads(self.rfile.read(int(self.headers["Content-Length"])))
        kopf = {"id": "1", "created": 0, "model": "probe"}
        if anfrage.get("stream"):
            wahlen = [
                {"index": 0, "delta": {"content": ANTWORT}, "finish_reason": None},
                {"index": 0, "delta": {}, "finish_reason": "stop"},
            ]
            teile = [json.dumps(kopf | {"object": "chat.completion.chunk", "choices": [wahl]}) for wahl in wahlen]
            strom = "".join(f"data: {teil}\n\n" for teil in [*teile, "[DONE]"])
            self.antworte("text/event-stream", strom.encode())
        else:
            wahl = {
                "index": 0,
                "message": {"role": "assistant", "content": ANTWORT},
                "finish_reason": "stop",
            }
            self.antworte("application/json", json.dumps(kopf | {"object": "chat.completion", "choices": [wahl]}).encode())

    def log_message(self, *_):
        pass


def warte_auf_signal(mac):
    signal = b"\xff" * 6 + bytes.fromhex(mac.replace(":", "")) * 16
    with socket.socket(socket.AF_INET, socket.SOCK_DGRAM) as karte:
        karte.bind(("", 9))
        print("hört zu", flush=True)
        while karte.recv(200) != signal:
            pass


if sys.argv[1] == "llm":
    ThreadingHTTPServer(("", 8080), Llm).serve_forever()
else:
    warte_auf_signal(sys.argv[2])
