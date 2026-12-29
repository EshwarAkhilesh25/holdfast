package com.eshwarakhilesh.holdfast.shared;

import java.util.List;

public record PageOf<T>(List<T> items, long total) {}
