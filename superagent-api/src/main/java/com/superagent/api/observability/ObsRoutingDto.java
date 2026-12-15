package com.superagent.api.observability;

import java.util.List;

/** How tasks got their model; {@code truncated}: only the newest {@code tasksCounted} tasks of the range were read. */
public record ObsRoutingDto(List<ObsRoutingRowDto> rows, int tasksCounted, boolean truncated) {
}
