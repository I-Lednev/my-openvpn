#!/usr/bin/env python3
"""Tiny LAN receiver for My OpenVPN heartbeat packets (no dependencies).

Listens on the same port for:
  * UDP datagrams containing JSON;
  * HTTP POST requests (default path /vpn-status) containing JSON.

Example:
    python heartbeat_receiver.py --port 9999
    python heartbeat_receiver.py --port 9999 --no-http

Then in the app: Heartbeat -> host = IP of this computer, port = 9999,
protocol = UDP or HTTP POST. The phone and computer must be on the same LAN.
"""

import argparse
import json
import socket
import threading
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer


def print_packet(source, payload):
    try:
        obj = json.loads(payload)
        text = json.dumps(obj, ensure_ascii=False, indent=2)
    except Exception:
        text = payload.decode("utf-8", "replace")
    print("\n=== heartbeat from %s ===" % source)
    print(text, flush=True)


def udp_loop(host, port):
    sock = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
    sock.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
    try:
        sock.bind((host, port))
    except OSError as exc:
        print("UDP bind failed: %s" % exc)
        return
    print("UDP listening on %s:%d" % (host, port), flush=True)
    while True:
        data, addr = sock.recvfrom(65535)
        print_packet("%s:%d (UDP)" % (addr[0], addr[1]), data)


class Handler(BaseHTTPRequestHandler):
    def do_POST(self):
        length = int(self.headers.get("Content-Length", "0"))
        body = self.rfile.read(length) if length > 0 else b"{}"
        print_packet("%s:%d (HTTP %s)" % (self.client_address[0], self.client_address[1], self.path), body)
        self.send_response(200)
        self.send_header("Content-Type", "text/plain; charset=utf-8")
        self.end_headers()
        self.wfile.write(b"ok")

    def log_message(self, fmt, *args):
        # Keep the console readable; packet contents are printed above.
        pass


def main():
    parser = argparse.ArgumentParser(description="My OpenVPN heartbeat receiver")
    parser.add_argument("--host", default="0.0.0.0", help="bind address (default: all interfaces)")
    parser.add_argument("--port", type=int, default=9999, help="UDP and HTTP port (default: 9999)")
    parser.add_argument("--no-udp", action="store_true", help="disable the UDP listener")
    parser.add_argument("--no-http", action="store_true", help="disable the HTTP listener")
    args = parser.parse_args()

    if not args.no_udp:
        threading.Thread(target=udp_loop, args=(args.host, args.port), daemon=True).start()
    if not args.no_http:
        try:
            httpd = ThreadingHTTPServer((args.host, args.port), Handler)
        except OSError as exc:
            print("HTTP bind failed: %s" % exc)
            httpd = None
        if httpd:
            print("HTTP listening on http://%s:%d/vpn-status" % (args.host, args.port), flush=True)
            httpd.serve_forever()
    else:
        threading.Event().wait()


if __name__ == "__main__":
    main()
