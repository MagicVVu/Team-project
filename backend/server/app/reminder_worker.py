"""Run a reminder scan from the existing backend container."""

import argparse
import logging
from uuid import UUID

from sqlalchemy import select

from app.database import SessionLocal
from app.models import Household
from app.services.reminders import scan_household
from app.services.v15_flags import enabled


log = logging.getLogger(__name__)


def run(household_id=None):
    with SessionLocal() as db:
        homes = [household_id] if household_id else list(db.scalars(select(Household.id)))
    scanned, failed = 0, 0
    for home in homes:
        if not enabled('reminders', home):
            continue
        try:
            with SessionLocal.begin() as db:
                updated = scan_household(db, home)
            scanned += int(updated)
        except Exception as error:
            # A failure in one household must leave the others eligible and
            # must not write SQL parameters or inventory names to logs.
            log.error('Reminder scan failed for household %s (%s)', home, type(error).__name__)
            failed += 1
    log.info('Reminder scan completed. Scanned=%d Failed=%d', scanned, failed)
    return 1 if failed else 0


def main():
    logging.basicConfig(level=logging.INFO)
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--household', type=UUID)
    args = parser.parse_args()
    raise SystemExit(run(args.household))


if __name__ == '__main__':
    main()
