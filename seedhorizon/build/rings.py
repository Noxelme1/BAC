# rings.py: what far land of the End looks like when sampled every STEP blocks, with the game's own sum that overflows (26.2 and before).
import numpy as np, sys
from PIL import Image
rng=np.random.default_rng(1234); P=rng.permutation(256); P=np.concatenate([P,P,P])
G=np.array([[1,1],[-1,1],[1,-1],[-1,-1],[1,0],[-1,0],[1,0],[-1,0],[0,1],[0,-1],[0,1],[0,-1]],float)
F2=.5*(3**.5-1); G2=(3-3**.5)/6
def simplex(x,y):
    s=(x+y)*F2; i=np.floor(x+s).astype(np.int64); j=np.floor(y+s).astype(np.int64); t=(i+j)*G2; a=x-(i-t); b=y-(j-t)
    u=a>b; i1=u.astype(np.int64); j1=1-i1; I=i&255; J=j&255; r=0
    for dx,dy,ii,jj in ((a,b,0,0),(a-i1+G2,b-j1+G2,i1,j1),(a-1+2*G2,b-1+2*G2,1,1)):
        g=G[P[I+ii+P[J+jj]]%12]; q=.5-dx*dx-dy*dy; r=r+np.where(q<0,0,q*q*q*q*(g[...,0]*dx+g[...,1]*dy))
    return 70*r
def height(x,z,old):
    x=x.astype(np.int64); z=z.astype(np.int64); best=np.full(x.shape,-100.)
    cx=np.trunc(x/2).astype(np.int64); cz=np.trunc(z/2).astype(np.int64); rx=x-2*cx; rz=z-2*cz
    if old:
        n=((x*x+z*z+2**31)%2**32-2**31).astype(np.float32); nan=n<0; best=np.clip(100-np.sqrt(np.maximum(n,0))*8,-100,80)
    for i in range(-10,11):
        for j in range(-10,11):
            px=cx+i; pz=cz+j; d=np.sqrt((rx-i*2.)**2+(rz-j*2.)**2); f=(np.abs(px)*3439.+np.abs(pz)*147.)%13+9
            ok=(px*px+pz*pz>4096)&(100-d*f>best); 
            if ok.any(): ok&=simplex(px.astype(float),pz.astype(float))<-.9
            best=np.where(ok,np.minimum(100-d*f,80),best)
    if old: best=np.where(nan,-100,best)
    return best
def mix(a,b):
    M=(1<<64)-1; h=(a.astype(np.uint64)*np.uint64(0x9E3779B97F4A7C15))^(b.astype(np.uint64)*np.uint64(0xC2B2AE3D27D4EB4F)); h^=h>>np.uint64(29); h*=np.uint64(0xBF58476D1CE4E5B9); return h^(h>>np.uint64(32))
def picture(step,old,jitter,n=440,at=(0,0)):
    k=step//8; g=(np.arange(n)-n//2)*k; x,z=np.meshgrid(g+at[0]//8//k*k,g+at[1]//8//k*k)
    if jitter: h=mix(x//k,z//k); x=x+(h%np.uint64(k)).astype(np.int64); z=z+((h>>np.uint64(20))%np.uint64(k)).astype(np.int64)
    return height(x,z,old)>-20
rows=[]
for step in (8192,32768):
    r=[picture(step,True,False),picture(step,True,True),picture(step,False,False),picture(step,False,True)]
    print(step,[round(float(p.mean()),3) for p in r]); rows.append(np.concatenate([np.pad(p,4,constant_values=True) for p in r],1))
Image.fromarray((np.concatenate(rows,0)*255).astype(np.uint8)).save('build/rings.png')
