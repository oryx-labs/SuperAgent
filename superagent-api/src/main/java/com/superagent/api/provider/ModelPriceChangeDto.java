package com.superagent.api.provider;

/**
 * One model's list price moving between two readings, newest first on the model page. {@code change} is the input
 * price's relative move: 0.2 is a 20% rise. A rise of 10% or more is also announced as an alert.
 */
public record ModelPriceChangeDto(String model, double beforeInput, double beforeOutput, double afterInput,
                                  double afterOutput, double change) {
}
