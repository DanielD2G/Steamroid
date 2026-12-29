#!/bin/bash
# Opens a game in Black on the reserved device from the terminal and reports what happened. See play.py.
exec python3 "$(dirname -- "${BASH_SOURCE[0]}")/play.py" "$@"
