# Publishes the committed state of the current branch to GitHub as "main",
# without the paths in PRIVATE, which are removed from the whole history.
# The rewrite is deterministic, so later runs only add the new commits.
GITHUB  ?= git@github.com:mhalama/tinystore.git
PRIVATE  = web clanek.md

.PHONY: publish

publish:
	@set -e; tmp=$$(mktemp -d); trap 'rm -rf "$$tmp"' EXIT; \
	git clone -q --no-local --single-branch --no-tags . "$$tmp/repo"; \
	cd "$$tmp/repo"; \
	FILTER_BRANCH_SQUELCH_WARNING=1 git filter-branch --prune-empty \
		--index-filter 'git rm -r -q --cached --ignore-unmatch $(PRIVATE)' HEAD >/dev/null; \
	test -z "$$(git log --format= --name-only HEAD -- $(PRIVATE))"; \
	git log --oneline | cat; \
	git push $(GITHUB) HEAD:refs/heads/main
