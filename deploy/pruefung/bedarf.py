"""Spielt für wachhalten.sh und wachhalten.ps1 die Wühlmaus. Antwortet mit dem, was gerade in der Datei steht.

    bedarf.py PORT DATEI   Inhalt „ja“, „nein“ oder etwas anderes für einen Fehler
"""

import sys
from http.server import BaseHTTPRequestHandler, HTTPServer


class Bedarf(BaseHTTPRequestHandler):
    def do_GET(self):
        with open(sys.argv[2], encoding="ascii") as datei:
            stand = datei.read().strip()
        richtig = self.path == "/api/llm/bedarf" and self.headers["X-Wuehlmaus-Schluessel"] == "geheim"
        if not richtig or stand not in ("ja", "nein"):
            self.send_error(401)
            return
        inhalt = b'{"gebraucht":true}' if stand == "ja" else b'{"gebraucht":false}'
        self.send_response(200)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(inhalt)))
        self.end_headers()
        self.wfile.write(inhalt)

    def log_message(self, *_):
        pass


HTTPServer(("127.0.0.1", int(sys.argv[1])), Bedarf).serve_forever()
