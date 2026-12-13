"""Current release gate. Archived version-specific checks keep their original inputs."""
import runpy
from pathlib import Path

if __name__ == '__main__':
    runpy.run_path(str(Path(__file__).with_name('validate_terrain_repair.py')), run_name='__main__')
