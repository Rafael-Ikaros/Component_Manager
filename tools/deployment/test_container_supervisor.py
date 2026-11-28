from __future__ import annotations

import unittest
from unittest.mock import patch

import container_supervisor as supervisor


class FakeProcess:
    def __init__(self, initial_code: int | None = None) -> None:
        self.returncode = initial_code
        self.terminated = False
        self.waited = False

    def poll(self) -> int | None:
        return self.returncode

    def terminate(self) -> None:
        self.terminated = True
        self.returncode = -15

    def wait(self, timeout: float | None = None) -> int:
        self.waited = True
        if self.returncode is None:
            self.returncode = 0
        return self.returncode

    def kill(self) -> None:
        self.returncode = -9


class ContainerSupervisorTests(unittest.TestCase):
    def setUp(self) -> None:
        supervisor.stopping = False

    def test_starts_api_and_nginx_and_stops_both_on_signal(self) -> None:
        api = FakeProcess()
        nginx = FakeProcess()
        commands: list[list[str]] = []
        sleep_calls = 0

        def spawn(command: list[str], **_kwargs: object) -> FakeProcess:
            commands.append(command)
            return api if len(commands) == 1 else nginx

        def sleep(_seconds: float) -> None:
            nonlocal sleep_calls
            sleep_calls += 1
            supervisor.stopping = True

        with (
            patch.object(supervisor.signal, "signal"),
            patch.object(supervisor.subprocess, "Popen", side_effect=spawn),
            patch.object(supervisor.time, "sleep", side_effect=sleep),
        ):
            result = supervisor.main()

        self.assertEqual(result, 0)
        self.assertEqual(len(commands), 2)
        self.assertIn("uvicorn", " ".join(commands[0]))
        self.assertIn("8787", commands[0])
        self.assertEqual(commands[1], ["nginx", "-g", "daemon off;"])
        self.assertEqual(sleep_calls, 1)
        self.assertTrue(api.terminated)
        self.assertTrue(nginx.terminated)

    def test_required_service_exit_fails_container_and_stops_peer(self) -> None:
        api = FakeProcess(initial_code=23)
        nginx = FakeProcess()
        processes = iter((api, nginx))
        with (
            patch.object(supervisor.signal, "signal"),
            patch.object(supervisor.subprocess, "Popen", side_effect=lambda *_a, **_k: next(processes)),
            patch.object(supervisor.time, "sleep"),
        ):
            result = supervisor.main()

        self.assertEqual(result, 23)
        self.assertTrue(nginx.terminated)


if __name__ == "__main__":
    unittest.main()
