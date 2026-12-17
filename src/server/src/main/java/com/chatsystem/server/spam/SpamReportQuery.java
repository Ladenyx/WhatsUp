package com.chatsystem.server.spam;

import com.chatsystem.common.api.ErrorCode;
import com.chatsystem.common.domain.SpamReviewStatus;
import com.chatsystem.server.api.ApiException;
import java.time.*;
import java.util.Locale;

public record SpamReportQuery(LocalDate fromDate, LocalDate toDate, String username, String email,
                              SpamReviewStatus status, String sortBy, String sortDir, int page, int size) {
    private static final ZoneId ZONE=ZoneId.of("Asia/Ho_Chi_Minh");
    public SpamReportQuery {
        if (fromDate!=null && toDate!=null && fromDate.isAfter(toDate)) {
            throw new ApiException(ErrorCode.INVALID_DATE_RANGE,"Từ ngày phải trước hoặc bằng Đến ngày.");
        }
        if ((fromDate!=null && (fromDate.getYear()<1 || fromDate.getYear()>9998))
                || (toDate!=null && (toDate.getYear()<1 || toDate.getYear()>9998))) {
            throw new ApiException(ErrorCode.INVALID_DATE_RANGE,"Ngày ngoài phạm vi hợp lệ.");
        }
        username=username==null?null:username.strip().toLowerCase(Locale.ROOT).replaceFirst("^@", "");
        email = email == null || email.isBlank() ? null : email.strip().toLowerCase(Locale.ROOT);
        sortBy=sortBy==null?"receivedAt":sortBy;
        sortDir=sortDir==null?"DESC":sortDir;
        if ((!sortBy.equals("receivedAt") && !sortBy.equals("username"))
                || (!sortDir.equals("ASC") && !sortDir.equals("DESC")) || page<0 || size<1 || size>100) {
            throw new ApiException(ErrorCode.VALIDATION_ERROR,"Bộ lọc hoặc sắp xếp không hợp lệ.");
        }
    }
    public Instant fromInstant() { return fromDate==null?null:fromDate.atStartOfDay(ZONE).toInstant(); }
    public Instant untilInstant() { return toDate==null?null:toDate.plusDays(1).atStartOfDay(ZONE).toInstant(); }
}
