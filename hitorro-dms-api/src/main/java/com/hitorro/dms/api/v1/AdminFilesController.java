package com.hitorro.dms.api.v1;

import com.hitorro.basedms.files.OrphanSweep;
import com.hitorro.basedms.files.SweepReport;
import com.hitorro.basedms.session.DMSSession;
import com.hitorro.dms.api.v1.ApiExceptions.BadRequestException;
import com.hitorro.dms.api.v1.ApiExceptions.ForbiddenException;
import com.hitorro.dms.api.v1.Dtos.OrphanStoreDto;
import com.hitorro.dms.api.v1.Dtos.OrphanSweepResultDto;
import com.hitorro.dms.api.web.DmsSessionFilter;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Duration;

/** {@code /api/v1/admin/files}: housekeeping of the file stores (HITORRO-106). Administrators only. */
@RestController
@RequestMapping("/api/v1")
@Tag(name = "admin")
public class AdminFilesController {
    /** The API never sweeps files younger than this, whatever the caller asks for. */
    static final int MIN_AGE_FLOOR_MINUTES = 60;

    @PostMapping("/admin/files/orphan-sweep")
    @Operation(operationId = "sweepOrphanFiles", summary = "Find and remove orphaned files in the file stores",
            description = "Lists the files in the file stores that no content row references, with their count and size. A dry run unless "
                    + "delete=true; then those files are deleted (each is checked against the database again just before). Files younger than "
                    + "minAgeMinutes (default and minimum 60) are never touched, so uploads in progress are safe. Rows are never changed. "
                    + "Administrators only (403 otherwise); minAgeMinutes below 60 is a 400.",
            responses = {@ApiResponse(responseCode = "200"), @ApiResponse(responseCode = "400", description = "minAgeMinutes is below 60"),
                    @ApiResponse(responseCode = "403", description = "not an administrator")})
    public OrphanSweepResultDto sweep(
            @Parameter(description = "true deletes the orphans; the default only reports them") @RequestParam(defaultValue = "false") boolean delete,
            @Parameter(description = "Only files at least this old are considered (minimum 60)") @RequestParam(defaultValue = "60") long minAgeMinutes,
            HttpServletRequest request) {
        DMSSession session = DmsSessionFilter.session(request);
        if (!session.getPrincipal().isAdmin() || session.getPrincipal().isAnonymous()) {
            throw new ForbiddenException();
        }
        if (minAgeMinutes < MIN_AGE_FLOOR_MINUTES) {
            throw new BadRequestException("minAgeMinutes must be at least " + MIN_AGE_FLOOR_MINUTES);
        }
        SweepReport r = OrphanSweep.run(session, delete, Duration.ofMinutes(minAgeMinutes));
        return new OrphanSweepResultDto(r.dryRun(), r.minAge().toMinutes(), r.scanned(), r.orphanCount(), r.orphanBytes(),
                r.skippedTooNew(), r.deletedCount(), r.deletedBytes(), r.failedCount(),
                r.stores().stream().map(s -> new OrphanStoreDto(s.store(), s.scanned(), s.orphanCount(), s.orphanBytes(),
                        s.skippedTooNew(), s.deletedCount(), s.deletedBytes(), s.failedCount())).toList(),
                r.sample());
    }
}
