package aisafe.aircrafts.infrastructure;

import aisafe.aircrafts.cqrs.projections.FleetEventStreamProjection;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * A3 WP1 c: the fleet read model (CQRS) is a projection of the event store and can be rebuilt by replay.
 */
@RestController
@RequestMapping("/api/v3/admin/projections/fleet")
@Tag(name = "Event Sourcing (v3)")
public class FleetProjectionAdminController {

    private final FleetEventStreamProjection projection;

    public FleetProjectionAdminController(FleetEventStreamProjection projection) {
        this.projection = projection;
    }

    @PostMapping("/rebuild")
    @Operation(summary = "Delete the fleet read model and rebuild it by replaying all aircraft events (ADMIN)")
    public ResponseEntity<FleetEventStreamProjection.RebuildResult> rebuild() {
        return ResponseEntity.ok(projection.rebuildFromScratch());
    }
}
