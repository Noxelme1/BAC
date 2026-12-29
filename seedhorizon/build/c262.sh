export PYTHONUTF8=1; python versions/make262.py; python build/t262.py; timeout 580 ./gradlew ${1:-compileJava} -Pmc=26.2 --console=plain > build/c262.log 2>&1; grep -c 'error:' build/c262.log; python - <<'P'
import re
L=open('build/c262.log',encoding='utf8',errors='replace').read().split('\n'); seen=set()
for i,l in enumerate(L):
    m=re.search(r'([\w]+\.java:\d+): error: (.*)',l)
    if m and m.group(0) not in seen:
        seen.add(m.group(0)); sym=[x.strip()[8:] for x in L[i+1:i+5] if 'symbol:' in x]
        print(m.group(1),m.group(2)[:110],'|',L[i+1].strip()[:150],'|',(sym or [''])[0].strip()[:90])
if not seen: print('\n'.join(L[-25:])[:2500])
P
