package aisafe.aircrafts.cqrs.projections;

import org.springframework.data.jpa.repository.JpaRepository;

public interface ProjectionCheckpointRepository extends JpaRepository<ProjectionCheckpoint, String> {
}
