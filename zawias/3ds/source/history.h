// Uzupełnia sesję o gry z historii systemu.
#pragma once
#include "core/state.h"
#include <3ds.h>

#define EPOCH_2000 946684800ll

// Liczy gry od startu sesji do teraz. Ustawia exact, games i ended.
void history_fill(Session *x, int64_t now);
