#!/usr/bin/env bash
# Runs the quick check-over (scripts/check.sh --quick) before every commit in this clone.
cd "$(dirname "$0")/.."
cat > .git/hooks/pre-commit <<'HOOK'
#!/usr/bin/env bash
exec bash scripts/check.sh --quick
HOOK
chmod +x .git/hooks/pre-commit
echo "Installed: scripts/check.sh --quick runs before each commit (skip once with git commit --no-verify)."
