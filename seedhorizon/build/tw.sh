# tw.sh NAME SPOTS [args]: distant and real land from the same places, side by side in build/NAME-i.png, with their mean colours
N=$1; S=$2; shift 2
T=${T:-420} RT=${RT:-410} W=300 LINES_MAX=40 ./load.sh $N same -Plodtest.cap=30 -Plodtest.stay=${STAY:-14} "-Plodtest.spots=$S" "$@" < /dev/null | grep -v 'times houses\|window\|checks'
cd build/run/clientGameTest/screenshots; python -I - $N <<'P'
from PIL import Image
import glob,sys
a=sorted(glob.glob('*same-*-a-lod.png'),key=lambda f:f[5:]); b=sorted(glob.glob('*same-*-b-real.png'),key=lambda f:f[5:])
for i,(x,y) in enumerate(zip(a,b)):
    A=Image.open(x).convert('RGB');B=Image.open(y).convert('RGB'); o=Image.new('RGB',(A.width*2,A.height)); o.paste(A,(0,0)); o.paste(B,(A.width,0)); o.save('../../../%s-%d.png'%(sys.argv[1],i))
    w,h=A.size; box=(w//2-90,h//2-90,w//2+90,h//2+90)
    m=[tuple(round(sum(p[k] for p in I.crop(box).getdata())/32400) for k in range(3)) for I in (A,B)]; print(i,'middle: ours',m[0],'real',m[1])
P
cd ../../../..
