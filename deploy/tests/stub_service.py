#!/usr/bin/env python3
"""自检用桩服务：在指定端口对任意路径返回固定 HTTP 状态码。

仅用于 ``deploy/tests/start_script_selftest.sh``：把三端的启动命令替换为桩服务，
从而在无 JDK 17 / 无 JSON 依赖 / 无真实 PostgreSQL 的环境下验证
「前置自检 → 后台拉起 → 端口就绪 → 健康轮询 → 停止」整条链路。

用法：python3 stub_service.py <port> [status]
"""

from __future__ import annotations

import sys
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer


def main() -> int:
    if len(sys.argv) < 2:
        print("usage: stub_service.py <port> [status]", file=sys.stderr)
        return 2
    port = int(sys.argv[1])
    status = int(sys.argv[2]) if len(sys.argv) > 2 else 200

    class Handler(BaseHTTPRequestHandler):
        def do_GET(self) -> None:  # noqa: N802 - BaseHTTPRequestHandler 约定
            body = b'{"status":"ok","stub":true}'
            self.send_response(status)
            self.send_header("Content-Type", "application/json")
            self.send_header("Content-Length", str(len(body)))
            self.end_headers()
            self.wfile.write(body)

        def log_message(self, *args: object) -> None:  # 静默访问日志
            return

    server = ThreadingHTTPServer(("127.0.0.1", port), Handler)
    server.serve_forever()
    return 0


if __name__ == "__main__":
    raise SystemExit(main())