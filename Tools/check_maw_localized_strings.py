"""All localized Android strings need a default for AAPT and the Telegram string pack."""
from pathlib import Path
import re
import xml.etree.ElementTree as ET

res = Path(__file__).resolve().parents[1] / "TMessagesProj/src/main/res"


def load(path):
    return {node.attrib['name']: ''.join(node.itertext()) for node in ET.parse(path).findall('string')}


base = load(res / 'values/strings.xml')
localized = list(res.glob('values-*/strings.xml'))
assert localized
missing = set()
for path in localized:
    missing.update(load(path).keys() - base.keys())
assert not missing, 'Missing default strings: ' + ', '.join(sorted(missing))
for name, value in base.items():
    if len(re.findall(r'(?<!%)%(?:\d+\$)?[ds]', value)) > 1:
        assert not re.search(r'(?<!%)%[ds]', value), 'Unnumbered placeholders: ' + name
print(len(localized), 'translations checked, defaults and positional arguments present')
