#!/bin/sh
set -eu

tag="${CNB_BRANCH:-}"
commit="${CNB_COMMIT:-}"
default_branch="${CNB_DEFAULT_BRANCH:-}"

[ "$default_branch" = "main" ] || {
  echo "Release tags are allowed only for the main default branch" >&2
  exit 1
}

printf '%s' "$tag" | grep -Eq '^v(0|[1-9][0-9]*)\.(0|[1-9][0-9]*)\.(0|[1-9][0-9]*)$' || {
  echo "Release tags must use the stable vX.Y.Z format" >&2
  exit 1
}

printf '%s' "$commit" | grep -Eq '^[A-Fa-f0-9]{7,64}$' || {
  echo "CNB_COMMIT must contain a Git commit SHA" >&2
  exit 1
}

git fetch --no-tags origin "refs/heads/main" || {
  echo "Could not fetch main to verify the release tag" >&2
  exit 1
}

if ! git merge-base --is-ancestor "$commit" FETCH_HEAD; then
  echo "Tag $tag points to a commit that is not reachable from main; release build blocked" >&2
  exit 1
fi

echo "Verified stable release tag $tag points to a commit reachable from main"
