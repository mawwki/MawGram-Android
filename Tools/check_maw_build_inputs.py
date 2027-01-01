"""Check local BuildConfig round trips and plaintext regressions without printing credentials.

Usage: python3 Tools/check_maw_build_inputs.py path/to/BuildConfig.java [path/to/Full.apk]
Run for a normal local build, without command-line overrides.
"""
from pathlib import Path
import re
import subprocess
import sys
import tempfile
import zipfile

root = Path(__file__).resolve().parents[1]
source = Path(sys.argv[1])
helper = root / 'TMessagesProj/src/main/java/org/telegram/messenger/BuildInput.java'
fields = """APP_ID APP_HASH MAWGIFT_BASE_URL MAWCONTROL_BASE_URL
            MAWGIFT_DESKTOP_URL MAWGIFT_PROXY_HOST MAWGIFT_PROXY_USER
            MAWGIFT_PROXY_PASS MAWCONTROL_CLIENT_KEY""".split()
contents = source.read_text()
errors = []
for key in fields:
    if not re.search(r'\b' + key + r'\s*=\s*(?:Integer\.parseInt\()?BuildInput\.decode\(', contents):
        errors.append(key + ' missing runtime reconstruction')

with tempfile.TemporaryDirectory() as temp:
    test = Path(temp) / 'Check.java'
    test.write_text(r'''
package org.telegram.messenger;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.Properties;
public class Check {
    public static void main(String[] args) throws Exception {
        Properties inputs = new Properties();
        try (InputStream in = new FileInputStream("API_KEYS")) { inputs.load(in); }
        for (String name : args) {
            String actual = String.valueOf(BuildConfig.class.getField(name).get(null));
            String expected = inputs.getProperty(name);
            if (expected != null) {
                if (name.equals("APP_ID") || name.equals("APP_HASH")) expected = expected.trim();
                if (name.equals("APP_HASH") && expected.startsWith("\"") && expected.endsWith("\""))
                    expected = expected.substring(1,expected.length()-1);
                if (!expected.equals(actual)) throw new AssertionError("Build input mismatch for " + name);
            }
            System.out.println(java.util.Base64.getEncoder().encodeToString(actual.getBytes(StandardCharsets.UTF_8)));
        }
    }
}
''')
    compiled = subprocess.run(['javac', '-d', temp, str(source), str(test)] +
                              ([str(helper)] if helper.is_file() else []), capture_output=True)
    if compiled.returncode:
        raise SystemExit('Cannot compile local BuildConfig check. Compiler output withheld.')
    proc = subprocess.run(['java', '-cp', temp, 'org.telegram.messenger.Check', *fields],
                          cwd=root, capture_output=True)
    if proc.returncode:
        raise SystemExit('Build input comparison failed. Values withheld.')
    import base64
    values = dict(zip(fields, map(base64.b64decode, proc.stdout.splitlines()), strict=True))
    if len(sys.argv) > 2:
        with zipfile.ZipFile(sys.argv[2]) as apk:
            dex = [n for n in apk.namelist() if re.fullmatch(r'classes\d*\.dex', n)]
            assert dex
            for entry in dex:
                data = apk.read(entry)
                for key, value in values.items():
                    # Short, generic values have many unrelated matches.
                    if len(value) >= 5 and value in data:
                        errors.append('Clear text in ' + entry + ' for ' + key)
            print('Checked', len(dex), 'DEX files')
if errors:
    raise SystemExit('\n'.join(errors))
print('Build inputs reconstructed, local values match')
