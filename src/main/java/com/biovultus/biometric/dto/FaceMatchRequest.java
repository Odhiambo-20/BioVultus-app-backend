package com.biovultus.biometric.dto;

import jakarta.validation.constraints.NotNull;
import java.util.List;

public record FaceMatchRequest(@NotNull List<Float> embedding) {}
