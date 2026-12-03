package com.livestream.channel;

import com.fasterxml.jackson.annotation.JsonProperty;

public record UpdateCategoryRequest(@JsonProperty(required = true) Long categoryId) {
}
