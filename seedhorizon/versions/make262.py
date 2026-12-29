"""Writes 26.2.json. Drawing in 26.2 is that of 26.3 under other names; making land works like in 1.21.11, whose rules are used again."""
import sys, re, json, os
P = '../seedhorizon-1.21.11/port'
sys.path.insert(0, P)
sys.dont_write_bytecode = True
import rules, new
R = re.compile
def java(t): return re.sub(r'\\(\d)', r'$\1', t.replace('$', '\\$'))
def rule(a, b):
	if isinstance(a, re.Pattern): return [a.pattern, java(b).replace('\\n', '\n') if '\\n' in b else java(b), 'regex']
	return [a, b]
def port(f, *without): return [rule(a, b) for a, b in rules.PER[f] if not any(w in (a.pattern if isinstance(a, re.Pattern) else a) for w in without)]
LV = r'net\.minecraft\.world\.level\.levelgen\.'
out = {
	'after': '26.3',
	'leaveOut': [], 'classtweakerWithout': [], 'classtweaker': [],
	'replace': {}, 'common': [],
}
exec(open(os.path.join(os.path.dirname(os.path.abspath(__file__)), '26.2.rules.py'), encoding='utf8').read())
json.dump(out, open('versions/26.2.json', 'w', encoding='utf8', newline='\n'), indent='\t', ensure_ascii=False)
