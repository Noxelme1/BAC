"""Makes the 1.21.1 version of the files that both versions share, from the ones of the main version."""
import re, sys, os, json
# Made from a finished state of the main version, not from what is being worked on.
MAIN = '../seedhorizon/build/steps/57-ports-base/src/main/'
SRC = MAIN + 'java/dev/seedhorizon/'
OUT = 'src/shared/java/dev/seedhorizon/'
import new
from rules import FILES, COMMON, PER
os.makedirs(OUT + 'compat', exist_ok=True)
own = set(os.listdir('src/main/java/dev/seedhorizon'))
bad = 0
for f in os.listdir(OUT):
    if f not in FILES and f.endswith('.java'): os.remove(OUT + f)
for f in FILES:
    s = open(SRC + f, encoding='utf8').read()
    for a, b in PER.get(f, []):
        if isinstance(a, re.Pattern):
            s, n = a.subn(lambda m: m.expand(b), s)
        else:
            n = s.count(a)
            s = s.replace(a, b)
        if n == 0:
            bad += 1
            print('NOT FOUND in', f, ':', str(a)[:150])
    for a, b in COMMON: s = re.sub(a, b, s)
    if not os.path.exists(OUT + f) or open(OUT + f, encoding='utf8').read() != s: open(OUT + f, 'w', encoding='utf8', newline='\n').write(s)
print(len(FILES), 'files,', bad, 'rules without a match')

# The shaders, written for uniforms one by one instead of blocks.
import shutil
OUT2 = 'src/shared/resources/assets/seedhorizon/'
A = MAIN + 'resources/assets/seedhorizon/'
os.makedirs(OUT2 + 'shaders', exist_ok=True)
for d in ('lang', 'textures'): shutil.copytree(A + d, OUT2 + d, dirs_exist_ok=True)
UNIFORMS = 'uniform mat4 ModelViewMat, TextureMat;\nuniform vec4 ColorModulator;\nuniform vec3 ModelOffset;\n'
for f in ('lod.vsh', 'lod.fsh', 'depth.vsh', 'depth.fsh', 'veil.fsh'):
    s = open(A + 'shaders/core/' + f, encoding='utf8').read()
    s = s.replace('#extension GL_ARB_separate_shader_objects : require\n', '').replace('gl_VertexIndex', 'gl_VertexID')
    s = re.sub(r'\bpacked\b(?!:)', 'about', s)
    s = re.sub(r'layout\(std140\) uniform DynamicTransforms \{.*?\};\n', UNIFORMS, s, flags=re.S)
    s = re.sub(r'layout\(std140\) uniform Projection \{.*?\};\n', 'uniform mat4 ProjMat;\n', s, flags=re.S)
    s = re.sub(r'layout\(std140\) uniform Fog \{.*?\};\n', 'uniform vec4 FogColor;\nuniform vec2 FogRange;\n', s, flags=re.S)
    s = s.replace('FogEnvironmentalEnd', 'FogRange.y').replace('FogEnvironmentalStart', 'FogRange.x')
    s = re.sub(r'layout\(location = \d\) (flat )?(in|out) (?!vec4 fragColor)', lambda m: (m.group(1) or '') + m.group(2) + ' ', s)
    open(OUT2 + 'shaders/' + f, 'w', encoding='utf8', newline='\n').write(s)
