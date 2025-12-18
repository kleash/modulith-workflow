package com.modulith.workflow.workflows.repository;

import com.modulith.workflow.workflows.domain.RepairPatch;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface RepairPatchRepository extends JpaRepository<RepairPatch, Long> {

    List<RepairPatch> findByScopeAndTargetIdOrderByAppliedAtDesc(String scope, String targetId);
}
