#!/bin/bash
# releases.sh [version …]: puts finished versions from D: on GitHub as releases, oldest first. What is there already is left alone.
gh=$(command -v gh || echo ~/scoop/shims/gh.exe); R=Noxelme1/BAC; D=/d/seedhorizon; HEAD=$(git rev-parse origin/main); FIRST=$(git rev-list --max-parents=0 origin/main)
NEWEST=${NEWEST:-$(ls $D | sed 's/-beta/~beta/' | sort -V | sed 's/~beta/-beta/' | tail -1)}
have=" $($gh release list -R $R --limit 200 --json tagName --jq '.[].tagName' | tr -d '\r' | tr '\n' ' ') "
all=${*:-$(ls $D | sed 's/-beta/~beta/' | sort -V | sed 's/~beta/-beta/')}
for v in $all; do
	[[ $have == *" v$v "* ]] && { echo "$v there"; continue; }
	# Older versions have no sources of their own here. Push before a new release.
	at=$FIRST; [ $v = "$NEWEST" ] && at=$HEAD
	o=(--latest=false); [[ $v == *beta* ]] && o+=(--prerelease); [ $v = "$NEWEST" ] && o=(--latest)
	files=(); for f in $D/$v/*.jar; do files+=("$(cygpath -m "$f")"); done
	$gh release create "v$v" "${files[@]}" -R $R --target $at --title "$v" --notes "" "${o[@]}" > /dev/null 2> build/rel.err && echo "$v ok ${#files[@]}" || { echo "$v FAILED: $(head -c 300 build/rel.err)"; exit 1; }
done
