#!/usr/bin/env python3
"""Run the Component Vault API and Web server in one container."""
from __future__ import annotations

import os
import signal
import subprocess
import sys
import time


stopping = False


def request_stop(_signum: int, _frame: object) -> None:
    global stopping
    stopping = True


def stop_processes(processes: list[subprocess.Popen[bytes]]) -> None:
    for process in processes:
        if process.poll() is None:
            process.terminate()
    deadline = time.monotonic() + 10
    for process in processes:
        if process.poll() is None:
            remaining = max(0.0, deadline - time.monotonic())
            try:
                process.wait(timeout=remaining)
            except subprocess.TimeoutExpired:
                process.kill()
                process.wait(timeout=3)


def main() -> int:
    signal.signal(signal.SIGTERM, request_stop)
    signal.signal(signal.SIGINT, request_stop)

    commands = [
        [sys.executable, "-m", "uvicorn", "app.main:app", "--host", "0.0.0.0", "--port", "8787"],
        ["nginx", "-g", "daemon off;"],
    ]
    processes: list[subprocess.Popen[bytes]] = []
    try:
        for command in commands:
            processes.append(subprocess.Popen(command, close_fds=True))
        print("Component Vault API and Web started in one container.", flush=True)

        while not stopping:
            for process, command in zip(processes, commands):
                exit_code = process.poll()
                if exit_code is not None:
                    print(
                        f"A required service exited ({' '.join(command)}), code={exit_code}; stopping the container.",
                        file=sys.stderr,
                        flush=True,
                    )
                    return exit_code or 1
            time.sleep(0.25)
        return 0
    finally:
        stop_processes(processes)


if __name__ == "__main__":
    raise SystemExit(main())
