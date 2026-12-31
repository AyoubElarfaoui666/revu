"""Check Rivu resource coverage and format arguments with Python 3."""
from pathlib import Path
import re
import xml.etree.ElementTree as ET

res = Path(__file__).resolve().parents[1] / 'app/src/main/res'
languages = [el.attrib['{http://schemas.android.com/apk/res/android}name']
             for el in ET.parse(res / 'xml/locales_config.xml').getroot()]
assert len(set(languages)) == len(languages) == 20

def catalog(code):
    suffix = {'en': '', 'id': '-in'}.get(code, '-' + code)
    result = {}
    for file in (res / ('values' + suffix)).glob('*.xml'):
        for entry in ET.parse(file).findall('string'):
            if entry.get('translatable') == 'false':
                continue
            key = entry.attrib['name']
            value = ''.join(entry.itertext()).strip()
            assert value and key not in result, (code, key)
            result[key] = sorted(re.findall(r'%(?:\d+\$)?[dsf]', value))
    return result

base = catalog('en')
assert base
shared = set(base)
for language in languages:
    translated = catalog(language)
    assert all(base.get(k) == args for k, args in translated.items()), language
    missing = set(base) - set(translated)
    print(f'{language}: {len(translated)}/{len(base)} strings, {len(missing)} English fallbacks')
    shared.intersection_update(translated)
print(f'{len(shared)} shared strings across {len(languages)} locales. Format arguments match.')
assert shared == set(base), sorted(set(base) - shared)
