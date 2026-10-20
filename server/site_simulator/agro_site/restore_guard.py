"""A restored point-in-time database must not automatically replay push deliveries."""


def restore_pending(db):
    row = db.execute("SELECT value FROM settings WHERE name='restore_review_required'").fetchone()
    return row is not None and row[0] != "0"


def store_restore_pending(store):
    with store.connect() as db:
        return restore_pending(db)
