package com.chatsystem.server.admin;

import com.chatsystem.common.api.OffsetPage;
import com.chatsystem.common.api.SortDirection;
import com.chatsystem.common.dto.group.GroupDetailDto;
import com.chatsystem.server.group.GroupRepository;
import java.util.UUID;
import org.springframework.web.bind.annotation.*;

/** Read-only A-08/A-09. SessionAuthenticationFilter enforces ADMIN_APP and the system ADMIN role. */
@RestController
@RequestMapping("/api/v1/admin/groups")
public class AdminGroupsController {
    private final GroupRepository repository;
    public AdminGroupsController(GroupRepository repository) { this.repository = repository; }

    @GetMapping
    public OffsetPage<GroupDetailDto.Summary> list(
            @RequestParam(name = "name", required = false) String name,
            @RequestParam(name = "sortBy", defaultValue = "createdAt") String sortBy,
            @RequestParam(name = "sortDir", defaultValue = "DESC") SortDirection sortDir,
            @RequestParam(name = "page", defaultValue = "0") int page,
            @RequestParam(name = "size", defaultValue = "25") int size) {
        return repository.adminGroups(name, sortBy, sortDir, page, size);
    }

    @GetMapping("/{id}")
    public GroupDetailDto detail(@PathVariable("id") UUID id) { return repository.adminDetail(id); }
}
