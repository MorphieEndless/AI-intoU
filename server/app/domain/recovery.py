"""Only password replacement can consume a recovery credential."""
import base64
import hashlib
import secrets
import time

import pyotp
from cryptography.fernet import Fernet, InvalidToken
from sqlalchemy import text

from app.config import settings
from app.db import session_scope
from app.domain.identity import get_user, list_tokens, revoke_token, set_password, verify_password
from app.models import User


def now():
    return int(time.time())


def _cipher():
    key = hashlib.sha256(b"authenticator-v1:" + settings.SECRET_KEY.encode()).digest()
    return Fernet(base64.urlsafe_b64encode(key))


def issue_temporary(user_id):
    with session_scope() as s:
        s.execute(text("BEGIN IMMEDIATE"))
        user = s.get(User, user_id)
        if not user or user.is_admin or not user.is_active:
            return None
        password = secrets.token_urlsafe(18)
        user.temporary_hash = hashlib.sha256(password.encode()).hexdigest()
        user.temporary_until = now() + 900
        return password


def start_enrollment(user_id, password):
    with session_scope() as s:
        s.execute(text("BEGIN IMMEDIATE"))
        user = s.get(User, user_id)
        if not user or not user.is_admin or not user.is_active or not verify_password(user, password):
            return None
        secret = pyotp.random_base32()
        user.pending_secret = _cipher().encrypt(secret.encode()).decode()
        user.pending_until = now() + 600
        return secret


def _verify(secret, code, timestamp):
    if not secret or len(code) != 6 or not code.isascii() or not code.isdigit():
        return False
    try:
        return pyotp.TOTP(_cipher().decrypt(secret.encode()).decode()).verify(code, for_time=timestamp)
    except InvalidToken:
        return False


def confirm(user_id, code):
    with session_scope() as s:
        s.execute(text("BEGIN IMMEDIATE"))
        user = s.get(User, user_id)
        t = now()
        if not (user and user.is_admin and user.is_active and (user.pending_until or 0) > t
                and _verify(user.pending_secret, code, t)):
            return False
        user.totp_secret, user.totp_step = user.pending_secret, t // 30
        user.pending_until = user.pending_secret = None
        return True


def recover(username, code, password):
    with session_scope() as s:
        # Serialize verification and consumption, including concurrent requests.
        s.execute(text("BEGIN IMMEDIATE"))
        user = get_user(s, username=username or "-")
        if not user or not user.is_active or code == password:
            return None
        t = now()
        if user.is_admin:
            if (user.totp_step or 0) >= t // 30 or not _verify(user.totp_secret, code, t):
                return None
            user.totp_step = t // 30
        elif not (user.temporary_hash and (user.temporary_until or 0) > t and
                  secrets.compare_digest(user.temporary_hash, hashlib.sha256(code.encode()).hexdigest())):
            return None
        set_password(s, password, user_id=user.id)
        for row in list_tokens(s, user):
            if not row.revoked_at:
                revoke_token(s, user, row.id)
        return user.id
