package com.superagent.web.media;

import com.superagent.api.ApiPaths;
import com.superagent.api.ApiResponse;
import com.superagent.api.media.MediaSettingsDto;
import com.superagent.media.MediaSettings;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/** The company's speech-to-text settings: on-demand vs automatic channel voice transcription, and the length cap. */
@RestController
public class MediaController {

    private final MediaSettings settings;

    public MediaController(MediaSettings settings) {
        this.settings = settings;
    }

    @PreAuthorize("hasRole('ADMIN')")
    @GetMapping(ApiPaths.MEDIA + "/transcribe-settings")
    public ApiResponse<MediaSettingsDto> get() {
        return ApiResponse.ok(dto(settings.current()));
    }

    @PreAuthorize("hasRole('ADMIN')")
    @PutMapping(ApiPaths.MEDIA + "/transcribe-settings")
    public ApiResponse<MediaSettingsDto> update(@RequestBody MediaSettingsDto request) {
        return ApiResponse.ok(dto(settings.save(new MediaSettings.Settings(request.autoChannel(),
                request.maxMinutes(), request.indexFiles()))));
    }

    private static MediaSettingsDto dto(MediaSettings.Settings s) {
        return new MediaSettingsDto(s.autoChannel(), s.maxMinutes(), s.indexFiles());
    }
}
