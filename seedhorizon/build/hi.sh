# hi.sh NAME SPOTS [args]: from high up, 26.3 with OpenGL, Sodium and Iris, as the player has it
N=$1; S=$2; shift 2; if [ -n "$NEW" ]; then unset MC; else export MC=${OLD:-26.3}; fi
T=${T:-560} RT=${RT:-550} W=640 LINES_MAX=400 ./load.sh $N px "-Plodtest.seed=@$(cygpath -m "$PWD/build/serverdata/seed123.txt")" "-Plodtest.spots=$S" -Plodtest.sharpness=${PX:-2} -Plodtest.cap=260 -Plodtest.wait=${WAIT:-20} -Pshaders "$@" 2>&1 | grep -v "long frames\|stuck\|renewed"
