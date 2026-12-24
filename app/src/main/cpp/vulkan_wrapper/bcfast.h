// BC blocks straight into the phone formats with the same block size, without decoding them to pixels first where the two
// formats say the same thing: BC7 -> ASTC 4x4, BC4 -> EAC R11. Any 16 or 8 bytes give a valid block.
#pragma once
#include <cstdint>

void rd_bc7_to_astc(uint8_t* block);   // 16 bytes, in place
void rd_bc4_to_eac(uint8_t* block);    // 8 bytes, in place
