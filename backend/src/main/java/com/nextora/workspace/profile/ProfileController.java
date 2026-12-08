package com.nextora.workspace.profile;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.ObjectMapper;

import static com.nextora.workspace.profile.ProfileDtos.*;

@RestController
@RequestMapping("/api/v1/profile")
public class ProfileController {

    private final ProfileService profileService;
    private final ObjectMapper objectMapper;

    public ProfileController(ProfileService profileService, ObjectMapper objectMapper) {
        this.profileService = profileService;
        this.objectMapper = objectMapper;
    }

    @GetMapping
    public Profile get() {
        return profileService.get();
    }

    @PatchMapping
    public Profile patch(@RequestBody byte[] body) {
        return profileService.patch(PatchProfileRequestReader.read(body, objectMapper));
    }

    @PostMapping("/work-rights-statement")
    public Profile applyWorkRightsStatement(@RequestBody ApplyWorkRightsStatementRequest request) {
        return profileService.applyWorkRightsStatement(request.statementId());
    }
}
