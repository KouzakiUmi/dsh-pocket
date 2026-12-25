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
if [ "$1 $2 $3" = "auth status --active" ]; then
    test -z "$GH_TOKEN" || exit 5
    test "$LOCAL" != offline || exit 1
    printf '%s' "$LOCAL"
elif [ "$1 $2 $3 $4" = "api --hostname github.com user" ]; then
    test "$GH_TOKEN" = test-grant || exit 6
    printf '%s' "$BOUND"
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

        def serve():
            for _ in range(7):
                conn, _ = server.accept()
                with conn:
                    if conn.recv(128) == b'gh-v1\n':
                        requests.append(True)
                        conn.sendall(b'test-grant\n')

        worker = threading.Thread(target=serve, daemon=True)
        worker.start()
        probe('test-grant')
        probe('manual', GH_TOKEN='manual')
        probe('', DSH_APP_SAFE_MODE='1')
        # Authentication management belongs to the real gh binary. A temporary
        # app grant must not make `gh auth login` refuse to write hosts.yml.
        probe('', 'auth', 'login')
        probe('', 'auth', 'status')
        for host in ('github.com', 'gist.github.com', 'github.com.test', 'example.org'):
            query = f'protocol=https\nhost={host}\n\n'.encode()
            result = subprocess.run(['git', 'credential', 'fill'], cwd=root, env=env,
                                    input=query, capture_output=True, timeout=6)
            allowed = host in ('github.com', 'gist.github.com')
            assert (result.returncode == 0 and b'password=test-only' in result.stdout) == allowed, host
        # A guest-local github.com login also wins over the app grant.
        local_config = root / '.config' / 'gh'
        local_config.mkdir(parents=True)
        (local_config / 'hosts.yml').write_text('github.com:\n    users:\n        local-user:\n            oauth_token: local-token\n')
        probe('')
        # LOCAL is only the account selected by gh's explicit 401 filter.
        probe('', LOCAL='offline', BOUND='local-user')
        probe('', LOCAL='local-user', BOUND='another-user')
        probe('test-grant', LOCAL='Local-User', BOUND='local-user')
        worker.join(3)
        assert len(requests) == 7
    probe('')


if __name__ == '__main__':
    with tempfile.TemporaryDirectory() as directory:
        check(Path(directory))
    print('Pocket Git and gh handoff passed')
