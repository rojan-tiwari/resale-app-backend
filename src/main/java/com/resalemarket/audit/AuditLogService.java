package com.resalemarket.audit;

import com.resalemarket.audit.dto.AuditLogResponse;
import com.resalemarket.common.response.PageResponse;
import jakarta.servlet.http.HttpServletRequest;
import java.util.Map;
import java.util.UUID;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/**
 * Writes and reads the administrator audit trail.
 *
 * <p>{@link #record} joins the caller's transaction, so an action and its record are committed together or not at all: there is no
 * administrative change without a trace, and no trace of a change that did not happen. The record is append-only. What goes into
 * {@code details} is chosen by the caller and must hold facts (a reason, the old and the new status), never a password, a token or
 * a message.
 */
@Service
@Transactional(readOnly = true)
public class AuditLogService {

    private static final TypeReference<Map<String, Object>> DETAILS = new TypeReference<>() { };
    private static final int MAX_IP = 45;

    private final AuditLogRepository repository;
    private final JsonMapper json;

    public AuditLogService(AuditLogRepository repository, JsonMapper json) {
        this.repository = repository;
        this.json = json;
    }

    /**
     * Records one administrative action.
     *
     * @param actorId    the administrator, or {@code null} when no person acted (the start-up bootstrap)
     * @param targetId   the id of what was acted on; its text form is stored
     * @param details    facts of the action; may be empty or {@code null}
     */
    @Transactional
    public void record(UUID actorId, AuditAction action, AuditTarget targetType, Object targetId, Map<String, ?> details) {
        repository.insert(
                actorId,
                action,
                targetType,
                targetId == null ? null : targetId.toString(),
                json.writeValueAsString(details == null ? Map.of() : details),
                currentClientAddress());
    }

    /** One page of the trail, newest first. */
    public PageResponse<AuditLogResponse> search(AuditLogFilter filter, Pageable pageable) {
        long total = repository.count(filter);
        var rows = repository.page(filter, pageable.getPageSize(), pageable.getOffset()).stream().map(this::toResponse).toList();
        return PageResponse.from(new PageImpl<>(rows, pageable, total));
    }

    private AuditLogResponse toResponse(AuditLogRepository.Row row) {
        return new AuditLogResponse(
                row.id(),
                row.actorId(),
                row.actorEmail(),
                AuditAction.valueOf(row.action()),
                AuditTarget.valueOf(row.targetType()),
                row.targetId(),
                row.detailsJson() == null ? Map.of() : json.readValue(row.detailsJson(), DETAILS),
                row.ipAddress(),
                row.createdAt());
    }

    /**
     * The address the current web request came from, or {@code null} outside a request (start-up, a scheduled job). Behind the
     * reverse proxy the {@code prod} profile makes this the visitor's own address ({@code server.forward-headers-strategy=native}).
     */
    private static String currentClientAddress() {
        if (!(RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attributes)) {
            return null;
        }
        HttpServletRequest request = attributes.getRequest();
        String address = request.getRemoteAddr();
        return address == null || address.length() > MAX_IP ? null : address;
    }
}
