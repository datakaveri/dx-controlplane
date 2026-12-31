#!/usr/bin/env python3
"""
One-off cleanup: revoke the shares of items that have been deleted from the catalogue.

Before item deletion revoked an item's shares, deleting an item left its rows in
aaa.shared_asset_visibility with status ACTIVE. This marks those rows DELETED -- exactly what a
provider's revoke does (status DELETED, updated_at = now) -- so they keep their history but no
longer count as live shares.

An item is treated as deleted when no document in the catalogue index has its id (terms query
on id.keyword, as verify_interactions_vs_elastic.py does).

Usage:
  python3 scripts/revoke_shares_of_deleted_items.py           # dry run: report only
  python3 scripts/revoke_shares_of_deleted_items.py --apply   # mark the shares DELETED

Output:
  - Console summary
  - revoked_shares_of_deleted_items.json  (item ids with the share rows found for each)

Config: ../secrets/leaderboard.ini ([elastic] url, index, user, password, batch_size and
[postgres] host, port, db, user, password, schema)
"""

import argparse
import configparser
import json
import logging
import os

import psycopg2
import requests
from requests.auth import HTTPBasicAuth

# -------------------------------------------------
# CONFIG
# -------------------------------------------------

BASE_DIR    = os.path.dirname(os.path.abspath(__file__))
CONFIG_PATH = os.path.join(BASE_DIR, "../secrets/leaderboard.ini")

config = configparser.RawConfigParser()
if not config.read(CONFIG_PATH):
    raise RuntimeError(f"Failed to load config: {CONFIG_PATH}")

ES_URL      = config.get("elastic", "url")
ES_INDEX    = config.get("elastic", "index")
ES_USER     = config.get("elastic", "user")
ES_PASSWORD = config.get("elastic", "password")
BATCH_SIZE  = config.getint("elastic", "batch_size")

PG_HOST     = config.get("postgres", "host")
PG_PORT     = config.getint("postgres", "port")
PG_DB       = config.get("postgres", "db")
PG_USER     = config.get("postgres", "user")
PG_PASSWORD = config.get("postgres", "password")
PG_SCHEMA   = config.get("postgres", "schema")

OUTPUT_FILE = os.path.join(BASE_DIR, "revoked_shares_of_deleted_items.json")

# -------------------------------------------------
# LOGGING
# -------------------------------------------------

logging.basicConfig(
    level=logging.INFO,
    format="%(asctime)s [%(levelname)s] %(message)s",
)
LOGGER = logging.getLogger("revoke-shares-of-deleted-items")

# -------------------------------------------------
# POSTGRES
# -------------------------------------------------

def fetch_active_share_counts(conn):
    """Item id -> number of ACTIVE share rows, for every item with at least one."""
    sql = f"""
        SELECT item_id::text, count(*)
        FROM {PG_SCHEMA}.shared_asset_visibility
        WHERE status = 'ACTIVE'
        GROUP BY item_id
    """
    with conn.cursor() as cur:
        cur.execute(sql)
        rows = cur.fetchall()

    result = {item_id: count for item_id, count in rows}
    LOGGER.info(
        "Items with ACTIVE shares: %d (%d share rows)", len(result), sum(result.values())
    )
    return result


def mark_shares_deleted(conn, item_ids):
    """Marks the ACTIVE shares of item_ids DELETED in one transaction; returns rows updated."""
    sql = f"""
        UPDATE {PG_SCHEMA}.shared_asset_visibility
        SET status = 'DELETED', updated_at = NOW()
        WHERE status = 'ACTIVE' AND item_id = ANY(%s::uuid[])
    """
    with conn:
        with conn.cursor() as cur:
            cur.execute(sql, (list(item_ids),))
            return cur.rowcount

# -------------------------------------------------
# ELASTICSEARCH: terms query on id.keyword (source field, not _id)
# -------------------------------------------------

def find_ids_in_elastic(item_ids):
    """Returns the subset of item_ids that have a catalogue document. Fails on any ES error."""
    found    = set()
    ids_list = list(item_ids)
    total    = len(ids_list)

    for offset in range(0, total, BATCH_SIZE):
        batch = ids_list[offset : offset + BATCH_SIZE]

        body = {
            "_source": ["id"],
            "size": len(batch),
            "query": {"terms": {"id.keyword": batch}},
        }

        resp = requests.post(
            f"{ES_URL}/{ES_INDEX}/_search",
            json=body,
            auth=HTTPBasicAuth(ES_USER, ES_PASSWORD),
            timeout=60,
        )
        resp.raise_for_status()

        for hit in resp.json().get("hits", {}).get("hits", []):
            found.add(hit["_source"]["id"])

        LOGGER.info(
            "Checked %d/%d item ids | found so far: %d",
            min(offset + BATCH_SIZE, total), total, len(found),
        )

    return found

# -------------------------------------------------
# MAIN
# -------------------------------------------------

def main():
    parser = argparse.ArgumentParser(description=__doc__.split("\n\n")[0])
    parser.add_argument(
        "--apply", action="store_true", help="mark the shares DELETED (default: dry run)"
    )
    parser.add_argument(
        "--allow-all-missing",
        action="store_true",
        help="proceed even if none of the shared items is found in the catalogue",
    )
    args = parser.parse_args()

    LOGGER.info("=== Revoke shares of deleted items STARTED (%s) ===",
                "APPLY" if args.apply else "DRY RUN")
    LOGGER.info("ES index  : %s", ES_INDEX)
    LOGGER.info("PG schema : %s", PG_SCHEMA)

    conn = psycopg2.connect(
        host=PG_HOST, port=PG_PORT, dbname=PG_DB,
        user=PG_USER, password=PG_PASSWORD,
    )
    try:
        share_counts = fetch_active_share_counts(conn)
        if not share_counts:
            LOGGER.info("No ACTIVE shares -- nothing to do.")
            return

        found = find_ids_in_elastic(set(share_counts))
        deleted_items = sorted(set(share_counts) - found)

        # Every shared item missing almost certainly means the wrong index, not mass deletion.
        if share_counts and not found and not args.allow_all_missing:
            raise SystemExit(
                f"None of the {len(share_counts)} shared items was found in index "
                f"'{ES_INDEX}'. Check the config; rerun with --allow-all-missing if this is "
                "really expected."
            )

        report = [{"itemId": i, "activeShares": share_counts[i]} for i in deleted_items]
        with open(OUTPUT_FILE, "w") as f:
            json.dump(report, f, indent=2)

        share_rows = sum(share_counts[i] for i in deleted_items)
        LOGGER.info("=== Results ===")
        LOGGER.info("Items with ACTIVE shares       : %d", len(share_counts))
        LOGGER.info("Still in the catalogue         : %d", len(found))
        LOGGER.info("Deleted (not in the catalogue) : %d", len(deleted_items))
        LOGGER.info("Their ACTIVE share rows        : %d", share_rows)
        LOGGER.info("Details written to             : %s", OUTPUT_FILE)

        if not deleted_items:
            return
        if not args.apply:
            LOGGER.info("Dry run: nothing changed. Rerun with --apply to mark them DELETED.")
            return

        updated = mark_shares_deleted(conn, deleted_items)
        LOGGER.info("Marked %d share rows DELETED", updated)
    finally:
        conn.close()


if __name__ == "__main__":
    main()
