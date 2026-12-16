package com.chatsystem.server.e2ee;

import com.chatsystem.common.dto.e2ee.E2eeModels.*;
import com.chatsystem.server.auth.AuthenticatedSession;
import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import java.util.UUID;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1")
public class E2eeController {
    private final E2eeService service;
    public E2eeController(E2eeService service) { this.service = service; }
    @PostMapping("/e2ee/devices")
    public Device register(HttpServletRequest http, @RequestBody Device device) {
        var actor = session(http); return service.register(actor.userId(), actor.deviceId(), device);
    }
    @GetMapping("/e2ee/devices")
    public List<DeviceState> devices(HttpServletRequest http) {
        return service.devices(session(http).userId());
    }

    @PostMapping("/e2ee/devices/{deviceId}/trust/approve")
    public void approve(HttpServletRequest http, @PathVariable UUID deviceId, @RequestBody Approval proof) {
        var actor = session(http);
        service.approve(actor.userId(), actor.deviceId(), deviceId, proof);
    }

    @PostMapping("/e2ee/devices/{deviceId}/trust/recovery")
    public void recover(HttpServletRequest http, @PathVariable UUID deviceId, @RequestBody Recovery proof) {
        var actor = session(http);
        service.recover(actor.userId(), actor.deviceId(), deviceId, proof);
    }

    @PostMapping("/e2ee/devices/{deviceId}/revoke")
    public void revoke(HttpServletRequest http, @PathVariable UUID deviceId, @RequestBody Revocation proof) {
        var actor = session(http);
        service.revoke(actor.userId(), actor.deviceId(), deviceId, proof);
    }

    @GetMapping("/e2ee/backups/current")
    public BackupStatus current(HttpServletRequest http) {
        var actor = session(http);
        return service.current(actor.userId(), actor.deviceId());
    }

    @PutMapping("/e2ee/backups")
    public Backup replace(HttpServletRequest http, @RequestBody BackupWrite request) {
        var actor = session(http);
        return service.replace(actor.userId(), actor.deviceId(), request);
    }

    @GetMapping("/groups/{id}/e2ee")
    public Context context(HttpServletRequest http, @PathVariable UUID id,
            @RequestParam(required = false) List<UUID> additionalUserIds) {
        var actor = session(http);
        return service.context(actor.userId(), actor.deviceId(), id, additionalUserIds == null ? List.of() : additionalUserIds);
    }
    @PostMapping("/groups/{id}/epochs")
    public void initialize(HttpServletRequest http, @PathVariable UUID id, @RequestBody Rotation request) {
        var actor = session(http); service.initialize(actor.userId(), actor.deviceId(), id, request);
    }
    @PostMapping("/groups/{id}/envelopes")
    public void share(HttpServletRequest http, @PathVariable UUID id, @RequestBody Share request) {
        var actor = session(http); service.share(actor.userId(), actor.deviceId(), id, request);
    }
    private static AuthenticatedSession session(HttpServletRequest http) {
        return (AuthenticatedSession) http.getAttribute(AuthenticatedSession.REQUEST_ATTRIBUTE);
    }
}
