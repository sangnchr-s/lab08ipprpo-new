package com.autoservice.repository;

import com.autoservice.model.RepairOrder;

import java.util.List;

public interface RepairRepository {

    void save(RepairOrder order);
    RepairOrder findById(String id);
    List<RepairOrder> findAll();
}
