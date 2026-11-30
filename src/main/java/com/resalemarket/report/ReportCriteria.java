package com.resalemarket.report;

import com.resalemarket.report.entity.ReportReason;
import com.resalemarket.report.entity.ReportStatus;
import java.util.UUID;

/** What an administrator may narrow the queue by; every part is optional. */
public record ReportCriteria(ReportStatus status, ReportReason reason, UUID listingId) {
}
