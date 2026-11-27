package com.example.aifinance.profile;

import com.example.aifinance.common.model.Enums.ChangeSource;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.OffsetDateTime;

@Entity
@Table(name = "profile_change_log")
public class ProfileChangeLog {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "user_id", nullable = false)
    private Long userId;

    @Column(name = "entity_type", nullable = false)
    private String entityType;

    @Column(name = "entity_name", nullable = false)
    private String entityName;

    @Column(nullable = false)
    private String action;

    @Column(name = "old_value")
    private String oldValue;

    @Column(name = "new_value")
    private String newValue;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private ChangeSource source;

    @Column(name = "changed_at", nullable = false)
    private OffsetDateTime changedAt = OffsetDateTime.now();

    protected ProfileChangeLog() {
    }

    public ProfileChangeLog(Long userId, String entityType, String entityName, String action,
                            String oldValue, String newValue, ChangeSource source) {
        this.userId = userId;
        this.entityType = entityType;
        this.entityName = entityName;
        this.action = action;
        this.oldValue = oldValue;
        this.newValue = newValue;
        this.source = source;
    }

    public String getEntityType() { return entityType; }
    public String getEntityName() { return entityName; }
    public String getAction() { return action; }
    public String getOldValue() { return oldValue; }
    public String getNewValue() { return newValue; }
    public ChangeSource getSource() { return source; }
    public OffsetDateTime getChangedAt() { return changedAt; }
}
