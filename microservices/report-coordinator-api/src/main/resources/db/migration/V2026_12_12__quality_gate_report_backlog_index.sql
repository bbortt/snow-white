/*
 * Copyright (c) 2026 Timon Borter <timon.borter@gmx.ch>
 * Licensed under the Polyform Small Business License 1.0.0
 * See LICENSE file for full details.
 */

-- The backlog gauge reads MIN(created_at) over the reports that are not finished, on every scrape.
-- Reports are timed out, never deleted (SW-018), so on a healthy deployment every row in the table
-- is terminal and none of them answers that query: idx_quality_gate_created_at leads with the right
-- column but would be walked from the oldest report ever stored.
--
-- Partial, so the index holds only the rows the gauge is about - a handful at any moment, however
-- large the table grows - and the aggregate becomes its first entry rather than a scan. The status
-- codes are literals because the code per status is the persisted contract (ARCH-006): 0 is
-- NOT_STARTED, 1 is IN_PROGRESS.
CREATE INDEX idx_quality_gate_report_unfinished
    ON quality_gate_report (created_at)
    WHERE report_status IN (0, 1);
