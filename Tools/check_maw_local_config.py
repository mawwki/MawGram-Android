"""Offline regression checks for accidental source or Git exposure of build inputs."""

import hashlib
import os
from pathlib import Path
import re
import subprocess
import tempfile
import unittest


ROOT = Path(__file__).resolve().parents[1]
PRIVATE = (
    'API_KEYS', 'API_KEYS.bak', 'local.properties', 'local.properties.bak',
    'TMessagesProj/google-services.json', 'TMessagesProj/src/full/google-services.json',
    'TMessagesProj/google-services.json.old', 'signing.properties', 'keystore.properties',
    'TMessagesProj/config/exteraGram.jks', 'release.keystore', 'release.p12',
    'release.pfx', 'release.pk8', 'service-account.json', 'firebase-adminsdk-example.json',
    '.env', '.env.local', 'secrets.properties', 'signing.properties.bak',
)
TEMPLATES = ('API_KEYS.example', 'local.properties.example')
# The upstream WebRTC fixture embeds a dummy key. Any edit requires a new review.
WEBRTC_FIXTURE = 'TMessagesProj/jni/voip/webrtc/pc/test/fake_rtc_certificate_generator.h'
WEBRTC_SHA256 = 'd74d9047677ba0c38dd54385d4749b07aaef7b063e6cf3dcdb18be197e66cc8f'
SENSITIVE_NAME = re.compile(
    r'^(?:API_KEYS.*|local\.properties.*|google-services\.json.*|'
    r'(?:signing|keystore|secrets)\.properties.*|\.env(?:\..*)?|'
    r'.*\.(?:keystore|jks|p12|pfx|pk8)|(?:.*firebase-adminsdk.*|service-account.*)\.json)$',
    re.I,
)

# Check literal assignments, never print source lines or the matched text.
LITERALS = {
    'telegram-id': rb'\bAPP_ID["\']?\s*[:,=]\s*["\']?[1-9][0-9]{2,9}\b',
    'telegram-hash': rb'\bAPP_HASH["\']?\s*[:,=]\s*[\\\x22\x27]*[a-fA-F0-9]{32}\b',
    'google-key': rb'\bAIza[A-Za-z0-9_-]{35}\b',
    'bot-token': rb'\b[1-9][0-9]{5,11}:[A-Za-z0-9_-]{35}(?![A-Za-z0-9_-])',
    'private-key': rb'-----BEGIN (?:RSA |EC |OPENSSH |ENCRYPTED )?PRIVATE KEY-----',
    'service-or-signing-literal': (
        rb'(?i)\b(?:SIGNING_KEY_(?:STORE_)?PASSWORD|storePassword|keyPassword|'
        rb'MAWGIFT_PROXY_PASS|MAWCONTROL_CLIENT_KEY|(?:SERVER|BOT|API|AUTH|ACCESS)_?TOKEN|'
        rb'CLIENT_SECRET)["\']?(?:\s*[:,=]\s*|\s+)["\']'
        rb'[^$\s"\'<>]{3,}["\']'
    ),
    'properties-literal': (
        rb'(?im)^\s*(?:SIGNING_KEY_(?:STORE_)?PASSWORD|storePassword|keyPassword|'
        rb'MAWGIFT_PROXY_PASS|MAWCONTROL_CLIENT_KEY|(?:SERVER|BOT|API|AUTH|ACCESS)_?TOKEN|'
        rb'CLIENT_SECRET)\s*[=:]\s*[^$\s"\'<>]{3,}\s*$'
    ),
}
RULES = {label: re.compile(value) for label, value in LITERALS.items()}


def git_files(root):
    """Include tracked files even when ignored. In source archives use a temporary empty index."""
    with tempfile.TemporaryDirectory() as temp:
        git = ['git', '-c', 'core.excludesFile=/dev/null', '-C', str(root)]
        if not (root / '.git').exists():
            subprocess.run(['git', 'init', '-q', temp], check=True)
            git += ['--git-dir=' + str(Path(temp) / '.git'), '--work-tree=' + str(root)]
        output = subprocess.check_output(git + ['ls-files', '-z', '--cached', '--others', '--exclude-standard'])
        return {os.fsdecode(name) for name in output.split(b'\0') if name}


def inspect_sources(root, files):
    findings = []
    scanned = 0
    for path in sorted(files):
        file = root / path
        if SENSITIVE_NAME.fullmatch(file.name) and path not in TEMPLATES:
            findings.append((path, 'private build input exposed to Git'))
            continue
        if file.is_symlink() or not file.is_file():
            continue
        with file.open('rb') as stream:
            head = stream.read(8192)
            if b'\x00' in head:
                continue
            source = head + stream.read()
        scanned += 1
        for label, pattern in RULES.items():
            if pattern.search(source):
                if (label == 'private-key' and path == WEBRTC_FIXTURE
                        and hashlib.sha256(source).hexdigest() == WEBRTC_SHA256):
                    continue
                findings.append((path, label))
    return scanned, findings


class BuildInputs(unittest.TestCase):
    def test_ignore_policy(self):
        with tempfile.TemporaryDirectory() as folder:
            root = Path(folder)
            (root / '.gitignore').write_bytes((ROOT / '.gitignore').read_bytes())
            for name in PRIVATE + TEMPLATES:
                p = root / name
                p.parent.mkdir(parents=True, exist_ok=True)
                p.touch()
            files = git_files(root)
            self.assertEqual(set(), files.intersection(PRIVATE))
            self.assertEqual(set(TEMPLATES), files.intersection(TEMPLATES))

    def test_templates(self):
        for name, required in zip(TEMPLATES, ({'APP_ID', 'APP_HASH'}, {'sdk.dir', 'python.build'})):
            path = ROOT / name
            self.assertTrue(path.is_file(), name)
            entries = set()
            for line in path.read_text().splitlines():
                if line.strip() and not line.lstrip().startswith('#'):
                    key, separator, value = line.partition('=')
                    self.assertTrue(separator and not value.strip(), name)
                    entries.add(key.strip())
            self.assertTrue(required <= entries, name)

    def test_synthetic_inputs(self):
        with tempfile.TemporaryDirectory() as folder:
            root = Path(folder)
            subprocess.run(['git', 'init', '-q', folder], check=True)
            (root / '.gitignore').write_text('API_KEYS\n')
            (root / 'API_KEYS').touch()
            subprocess.run(['git', '-C', folder, 'add', '-f', 'API_KEYS'], check=True)
            fixture = root / WEBRTC_FIXTURE
            fixture.parent.mkdir(parents=True)
            fixture.write_bytes(b'-----BEGIN ' + b'PRIVATE KEY-----')
            (root / 'fixture').write_bytes(b'\n'.join([
                b'APP_ID=' + b'1' * 6,
                b'APP_HASH=' + b'a' * 32,
                b'AIza' + b'z' * 35,
                b'1' * 9 + b':' + b'a' * 35,
                b'-----BEGIN ' + b'PRIVATE KEY-----',
                b'storePassword ' + b'"synthetic"',
                b'SERVER_TOKEN=' + b'synthetic',
            ]))
            _, findings = inspect_sources(root, git_files(root))
            self.assertEqual(set(RULES), {label for name, label in findings if name == 'fixture'})
            self.assertIn(('API_KEYS', 'private build input exposed to Git'), findings)
            self.assertIn((WEBRTC_FIXTURE, 'private-key'), findings)

    def test_project_sources(self):
        files = git_files(ROOT)
        scanned, findings = inspect_sources(ROOT, files)
        print(f'Project inventory: {len(files)} paths, {scanned} text files. '
              f'Git index present: {(ROOT / ".git").exists()}.')
        self.assertFalse(findings, findings)


if __name__ == '__main__':
    unittest.main()
