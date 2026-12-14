# The backend test command needs Python packages in the system Python

Status: answered (installed --user)

`commands.backend_test` runs `python -m pytest server/tests -q` with the system Python. It has numpy, pandas,
onnxruntime and pydantic, but not pytest, scikit-learn, tokenizers or joblib. The shell guard does not let a worker
install outside its worktree, so I installed `server[dev]` into the git-ignored `server/.venv` in my worktree and ran
the tests with it first on PATH (all passed).

Needed, once, by the human: `python -m pip install --user pytest scikit-learn tokenizers joblib`
(no editable install is needed for the tests: `server/pyproject.toml` puts `server/` on the import path).

- If installed: the test command works as configured.
- If not: every run of the backend test command, including `merge.py land`, fails unless a venv with
  `server[dev]` is first on PATH. Frontend or ops landings are affected only if their commands run these tests.
