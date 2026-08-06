package com.sec.alert.alert.pipeline;

import com.sec.alert.alert.entity.StandardAlertDTO;
import lombok.Getter;
import lombok.Setter;
import java.util.ArrayList;
import java.util.List;

@Getter
@Setter
public class AlertEvent {
    private List<StandardAlertDTO> alerts = new ArrayList<>();

    public void reset(List<StandardAlertDTO> values) {
        this.alerts = new ArrayList<>(values);
    }

    public void clear() {
        this.alerts.clear();
    }
}
