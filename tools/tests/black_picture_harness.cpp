// Prints whether a grid with N lit cells of the given brightness counts as a picture.
#include "picture_probe.h"
#include <stdio.h>
#include <stdlib.h>

int main(int, char **argv) {
    static uint8_t grid[steamroid::kGridWidth * steamroid::kGridHeight * 4];
    for (int i = 0; i < steamroid::kGridWidth * steamroid::kGridHeight; ++i) {
        grid[i * 4 + 2] = i < atoi(argv[1]) ? (uint8_t)atoi(argv[2]) : 0;
        grid[i * 4 + 3] = 255;
    }
    puts(steamroid::lit(grid) ? "picture" : "black");
}
