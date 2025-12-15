package com.modulith.workflow.trade.repository;

import com.modulith.workflow.trade.domain.TradeType;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface TradeTypeRepository extends JpaRepository<TradeType, Long> {
    Optional<TradeType> findByCode(String code);
}
