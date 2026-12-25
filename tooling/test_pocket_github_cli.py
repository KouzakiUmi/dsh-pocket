"""Exercise Pocket's Git + gh handoff on Linux without a real GitHub account."""

import os
from pathlib import Path
import socket
import subprocess
import sys
import tempfile
import threading
import uuid


ASSETS = Path(__file__).resolve().parents[1] / 'app/android/app/src/main/assets/pocket-github'


def check(root):
    name = 'pocket-test-' + uuid.uuid4().hex + '-'
    uid = next(line.split()[1] for line in Path('/proc/self/status').read_text().splitlines()
               if line.startswith('Uid:'))
    launcher, stub = root / 'gh', root / 'stub'
    script = (ASSETS / 'gh').read_text().replace('/opt/python/bin/python3', sys.executable)
    launcher.write_text(script.replace('dsh-pocket-gh-', name).replace('/opt/node/bin/gh', str(stub)))
    launcher.chmod(0o700)
    config = root / 'gitconfig'
    config.write_text((ASSETS / 'gitconfig').read_text().replace('/usr/local/bin/gh', str(launcher)))
    stub.write_text("""#!/bin/sh
if [ "$1 $2" = "auth status" ] && [ -n "$EXPECT" ]; then
    test "$3" = --active && test "$GH_TOKEN" = "$EXPECT"
elif [ "$1 $2 $3" = "auth git-credential get" ]; then
    test "$GH_TOKEN" = test-grant || exit 4
    printf 'username=example\\npassword=test-only\\n'
else
    test "$GH_TOKEN" = "$EXPECT"
fi
""")
    stub.chmod(0o700)
    env = dict(PATH=os.environ['PATH'], HOME=str(root), GIT_CONFIG_SYSTEM=str(config), GIT_TERMINAL_PROMPT='0')

    def probe(expected, *args, **extra):
        subprocess.run([launcher, *(args or ('probe',))], env=dict(env, EXPECT=expected, **extra), cwd=root, check=True)

    with socket.socket(socket.AF_UNIX, socket.SOCK_STREAM) as server:
        server.bind('\0' + name + uid)
        server.listen(1)
        server.settimeout(7)
        requests = []
        current = [b'test-grant']

        def serve():
            while True:
                conn, _ = server.accept()
                with conn:
                    request = conn.recv(128)
                    if request == b'stop':
                        return
                    if request == b'gh-v1\n':
                        requests.append(True)
                        conn.sendall(current[0] + b'\n')

        worker = threading.Thread(target=serve, daemon=True)
        worker.start()
        probe('test-grant')
        probe('manual', GH_TOKEN='manual')
        probe('', DSH_APP_SAFE_MODE='1')
        probe('', GITHUB_TOKEN='manual')
        probe('', 'auth', 'token')
        probe('', 'auth', 'status', '--show-token')
        probe('', 'auth', 'status', '-at')
        probe('', 'auth', 'status', '--hostname=example.org')
        probe('', 'auth', 'login', '-h', 'example.org')
        probe('', 'api', '--hostname', 'example.org', 'user')
        probe('', 'repo', 'view', GH_HOST='example.org')
        probe('', 'auth', 'git-credential', 'erase')
        probe('', 'auth', 'git-credential', 'store')
        assert len(requests) == 1
        # The same grant wins for status, API and HTTPS Git, even with a
        # stale or different guest account. Never edit that account on disk.
        local = root / '.config' / 'gh' / 'hosts.yml'
        local.parent.mkdir(parents=True)
        original = 'github.com:\n    user: local-user\n'
        local.write_text(original)
        probe('test-grant', 'auth', 'status', '-h', 'github.com')
        probe('test-grant', 'api', 'user')
        for action in ('login', 'logout', 'refresh', 'switch'):
            result = subprocess.run([launcher, 'auth', action], env=env, cwd=root, capture_output=True)
            assert result.returncode != 0 and b'DSH Pocket' in result.stderr
            assert b'test-grant' not in result.stdout + result.stderr
        for host in ('github.com', 'gist.github.com', 'github.com.test', 'example.org'):
            query = f'protocol=https\nhost={host}\n\n'.encode()
            result = subprocess.run(['git', 'credential', 'fill'], cwd=root, env=env,
                                    input=query, capture_output=True, timeout=6)
            allowed = host in ('github.com', 'gist.github.com')
            assert (result.returncode == 0 and b'password=test-only' in result.stdout) == allowed, host
        current[0] = b'rotated-grant'
        probe('rotated-grant', 'auth', 'status')
        probe('rotated-grant', 'api', 'user')
        assert local.read_text() == original
        with socket.socket(socket.AF_UNIX, socket.SOCK_STREAM) as end:
            end.connect(server.getsockname())
            end.sendall(b'stop')
        worker.join(3)
        assert not worker.is_alive()
        assert len(requests) == 11
    # The app has unbound the account. No grant survives the next command.
    probe('')
    probe('', 'auth', 'status')
    probe('', 'auth', 'login')


if __name__ == '__main__':
    with tempfile.TemporaryDirectory() as directory:
        check(Path(directory))
    print('Pocket Git and gh handoff passed')
