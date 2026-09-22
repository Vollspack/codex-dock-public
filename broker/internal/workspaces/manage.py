import json, os, pathlib, re, subprocess, sys

root = pathlib.Path(sys.argv[1]).resolve() if len(sys.argv) > 1 and sys.argv[1] else pathlib.Path.home() / 'codex'

def git(repo, *args):
    return subprocess.run(['git', '-c', 'core.hooksPath=/dev/null', '-C', str(repo), *args], check=True, capture_output=True, text=True, timeout=12).stdout.strip()

def directory(value):
    if not isinstance(value, str) or not value.startswith('/') or len(value) > 4096 or any(c in value for c in '\x00\r\n'):
        raise ValueError('Absoluten WSL-Pfad angeben.')
    p = pathlib.Path(value)
    if not p.is_dir():
        raise ValueError('Arbeitsordner existiert nicht. Vorhandenen Ordner wählen oder Neu anlegen verwenden.')
    return p.resolve()

def repositories():
    return [p for p in sorted(root.iterdir()) if not p.name.startswith('.') and p.is_dir() and (p / '.git').exists()]

def repository(value):
    p = directory(value)
    if p not in [x.resolve() for x in repositories()]:
        raise ValueError('Repository bitte aus der aktuellen Liste auswählen.')
    git(p, 'rev-parse', '--show-toplevel')
    return p

def main(q):
    action = q.get('action')
    if action == 'list':
        folders = [root] if root.is_dir() else []
        repos = repositories() if root.is_dir() else []
        if root.is_dir():
            folders += [p for p in sorted(root.iterdir()) if p.is_dir() and not p.name.startswith('.')]
        wr = root / 'worktrees'
        if wr.is_dir():
            folders += [p for p in sorted(wr.iterdir()) if p.is_dir() and not p.name.startswith('.')]
        for repo in repos:
            for line in git(repo, 'worktree', 'list', '--porcelain').splitlines():
                if line.startswith('worktree '):
                    p = pathlib.Path(line[9:])
                    if p.is_dir(): folders.append(p)
        return dict(root=str(wr), folders=sorted(set(str(p) for p in folders)), repositories=sorted(set(str(p.resolve()) for p in repos)))
    if action == 'branches':
        repo = repository(q.get('repository'))
        branches = git(repo, 'for-each-ref', '--format=%(refname:short)', 'refs/heads/').splitlines()
        return dict(repository=str(repo), branches=branches)
    if action != 'prepare': raise ValueError('Unbekannte Ordneraktion.')
    mode = q.get('mode', 'existing') or 'existing'
    if mode == 'existing': return dict(cwd=str(directory(q.get('cwd'))))
    if mode not in ('folder', 'worktree'): raise ValueError('Ungültiger Ordnertyp.')
    name = q.get('name', '')
    if not re.fullmatch(r'[A-Za-z0-9][A-Za-z0-9._-]{0,79}', name) or name in ('.', '..'):
        raise ValueError('Ordnername: 1–80 Zeichen, Buchstaben, Zahlen, Punkt, Bindestrich oder Unterstrich.')
    wr = root / 'worktrees'
    if wr.is_symlink(): raise ValueError('worktrees darf keine Verknüpfung sein.')
    target = wr / name
    if target.exists() or target.is_symlink(): raise ValueError('Ziel existiert bereits. Bitte als vorhandenen Ordner auswählen.')
    if mode == 'worktree':
        repo = repository(q.get('repository'))
        base = q.get('baseBranch', '')
        branch = q.get('branch', '')
        if base not in git(repo, 'for-each-ref', '--format=%(refname:short)', 'refs/heads/').splitlines():
            raise ValueError('Ausgangsbranch bitte aus der aktuellen Liste wählen.')
        if not re.fullmatch(r'[A-Za-z0-9][A-Za-z0-9._/-]{0,99}', branch): raise ValueError('Ungültiger neuer Branchname.')
        git(repo, 'check-ref-format', '--branch', branch)
        # Existing branches are never reset or checked out with force.
        wr.mkdir(parents=True, exist_ok=True)
        git(repo, 'worktree', 'add', '-b', branch, str(target), 'refs/heads/' + base)
    else:
        wr.mkdir(parents=True, exist_ok=True)
        target.mkdir()
    return dict(cwd=str(directory(str(target))))

try:
    print(json.dumps(main(json.load(sys.stdin))))
except ValueError as e:
    print(json.dumps(dict(error=str(e))))
except subprocess.TimeoutExpired:
    print(json.dumps(dict(error='Git-Zeitlimit erreicht. Ordner und Branch prüfen; nicht automatisch erneut anlegen.')))
except subprocess.CalledProcessError:
    print(json.dumps(dict(error='Git-Aktion fehlgeschlagen. Branch möglicherweise bereits vorhanden. Ordner/Branches prüfen; nicht automatisch wiederholen.')))
except OSError:
    print(json.dumps(dict(error='Ordnerzugriff fehlgeschlagen. Pfad und Berechtigungen prüfen.')))
