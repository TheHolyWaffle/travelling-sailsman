"""Prints one line per test plus anything the tests printed."""
import glob, xml.etree.ElementTree as E
for f in sorted(glob.glob('build/test-results/test/*.xml')):
    r = E.parse(f).getroot()
    for c in r.iter('testcase'):
        x = c.find('failure')
        print('ok  ' if x is None else 'FAIL', c.get('time') + 's', c.get('classname').split('.')[-1] + '.' + c.get('name'), '' if x is None else x.text[:600])
    print((r.findtext('system-out') or '').strip())
