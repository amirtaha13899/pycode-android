"""PyCode Python runner.

This module runs inside the dedicated ``:python`` Android process.  It executes
the user's code with the real CPython interpreter bundled by Chaquopy and sends
JSON events to the UI process.
"""

import builtins
import itertools
import json
import os
import sys
import time
import traceback


def run(code, filename, workspace, sink, input_queue):
    """Execute *code* and emit stream/input/error/exit events through *sink*."""
    os.chdir(workspace)

    # Make sibling modules importable, like ``python script.py`` does.
    for entry in (workspace, os.path.dirname(filename)):
        if entry and entry not in sys.path:
            sys.path.insert(0, entry)

    def emit(event):
        try:
            sink.onEvent(json.dumps(event, ensure_ascii=False))
        except Exception:
            # The UI process may be gone (for example after Stop).
            pass

    class Stream:
        def __init__(self, event_type):
            self._event_type = event_type
            self.encoding = "utf-8"
            self.errors = "replace"

        def write(self, data):
            if data is None:
                return 0
            if not isinstance(data, str):
                data = str(data)
            if data:
                emit({"type": self._event_type, "text": data})
            return len(data)

        def writelines(self, lines):
            for line in lines:
                self.write(line)

        def flush(self):
            pass

        def isatty(self):
            return False

        def readable(self):
            return False

        def writable(self):
            return True

        def seekable(self):
            return False

        def fileno(self):
            raise OSError("fileno is not supported by the PyCode console")

        def close(self):
            pass

    input_counter = itertools.count(1)

    def fake_input(prompt=""):
        prompt_text = "" if prompt is None else str(prompt)
        request_id = str(next(input_counter))
        emit({"type": "input_request", "id": request_id, "prompt": prompt_text})
        # Blocks this Python worker thread until PythonService.provideInput().
        answer = input_queue.take()
        return str(answer)

    def emit_traceback(exc, formatted):
        target_file = None
        target_line = 1
        target_column = 1

        if isinstance(exc, SyntaxError):
            if isinstance(exc.filename, str) and exc.filename:
                target_file = exc.filename
            target_line = int(exc.lineno or 1)
            target_column = int(exc.offset or 1)
        else:
            frames = traceback.extract_tb(exc.__traceback__)
            chosen = None
            workspace_real = os.path.realpath(workspace)
            for frame in reversed(frames):
                real = os.path.realpath(frame.filename) if frame.filename else ""
                if real == os.path.realpath(filename) or real.startswith(workspace_real + os.sep):
                    chosen = frame
                    break
            if chosen is None and frames:
                chosen = frames[-1]
            if chosen is not None:
                target_file = chosen.filename
                target_line = int(chosen.lineno or 1)
                target_column = int((chosen.colno or 0) + 1)

        if not target_file:
            target_file = filename

        emit({
            "type": "traceback",
            "text": formatted,
            "file": target_file,
            "line": max(1, target_line),
            "column": max(1, target_column),
        })

    stdout = Stream("stdout")
    stderr = Stream("stderr")
    old_stdout = sys.stdout
    old_stderr = sys.stderr
    old_stdin = sys.stdin
    old_input = builtins.input

    namespace = {
        "__name__": "__main__",
        "__file__": filename,
        "__package__": None,
        "__builtins__": builtins,
        "input": fake_input,
    }

    exit_code = 0
    started = time.perf_counter()
    sys.stdout = stdout
    sys.stderr = stderr
    builtins.input = fake_input
    try:
        compiled = compile(code, filename, "exec")
        exec(compiled, namespace)
    except SystemExit as exc:
        if exc.code is None:
            exit_code = 0
        elif isinstance(exc.code, int):
            exit_code = int(exc.code)
        else:
            stderr.write(str(exc.code) + "\n")
            exit_code = 1
    except BaseException as exc:  # noqa: BLE001 - keep user code failures inside the runner
        exit_code = 1
        emit_traceback(exc, traceback.format_exc())
    finally:
        sys.stdout = old_stdout
        sys.stderr = old_stderr
        sys.stdin = old_stdin
        builtins.input = old_input
        emit({
            "type": "exit",
            "code": exit_code,
            "durationMs": int((time.perf_counter() - started) * 1000),
        })
