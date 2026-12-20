"""WSGI entry point for Gunicorn (see README for the exact command)."""

from __future__ import annotations

from pangguai_server import create_app

app = create_app()
application = app
