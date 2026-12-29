# rc.sh NAME SPOTS [args]: 26.4.1, Vulkan, without a pack. SOD=1 with Sodium. NEAR real chunks. MC=26.3 for that one
N=$1; S=$2; shift 2; X=""; [ -n "$SOD" ] && X="-Pshaders -PnoIris"
T=${T:-420} RT=${RT:-410} W=700 LINES_MAX=400 ./load.sh $N px "-Plodtest.seed=@$(cygpath -m "$PWD/build/serverdata/seed123.txt")" "-Plodtest.spots=$S" -Plodtest.sharpness=${PX:-6} -Plodtest.cap=260 -Plodtest.wait=${WAIT:-30} -Plodtest.near=${NEAR:-16} -Plodtest.wide=${WIDE:-2560} $X "$@" 2>&1 | grep -v "long frames\|stuck\|renewed" | sed 's/LODTEST px //' | cut -c1-${C:-420}
for i in 0 1 2; do f=$(ls build/run/clientGameTest/screenshots/*lod-px-$i.png 2>/dev/null | head -1); [ -n "$f" ] && cp "$f" build/px/$N-$i.png; done
