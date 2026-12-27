# Python test package for CustoMIUIzer A14 tool validation.
import os
from contextlib import contextmanager


@contextmanager
def temporary_env(**values: str):
    """Keep subprocesses in sync without clearing unrelated empty variables on Windows."""
    previous = {key: os.environ.get(key) for key in values}
    try:
        os.environ.update(values)
        yield
    finally:
        for key, value in previous.items():
            if value is None:
                os.environ.pop(key, None)
            else:
                os.environ[key] = value
