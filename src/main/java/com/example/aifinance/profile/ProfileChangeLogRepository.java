package com.example.aifinance.profile;

import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ProfileChangeLogRepository extends JpaRepository<ProfileChangeLog, Long> {
    List<ProfileChangeLog> findTop50ByUserIdOrderByChangedAtDesc(Long userId);
}
