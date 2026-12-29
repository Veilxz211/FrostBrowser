# make          -> zawias.3dsx i zawias.cia (w obrazie devkitpro/devkitarm, patrz build.sh)
# make test     -> testy rdzenia na komputerze
# make TEST=1   -> wersja do emulatora: historia gier z pliku na karcie SD
TOOLS   := $(DEVKITPRO)/tools/bin
CC      := $(DEVKITARM)/bin/arm-none-eabi-gcc
B       := build$(if $(TEST),-test)
ARCH    := -march=armv6k -mtune=mpcore -mfloat-abi=hard -mtp=soft
CFLAGS  := -g -O2 -Wall -Wextra -std=gnu11 -mword-relocations -ffunction-sections $(ARCH) -D__3DS__ \
           $(if $(TEST),-DZAWIAS_TEST) -I$(B) -I$(DEVKITPRO)/libctru/include -I$(DEVKITPRO)/portlibs/3ds/include
LIBS    := -L$(DEVKITPRO)/libctru/lib -L$(DEVKITPRO)/portlibs/3ds/lib -ljansson -lcitro2d -lcitro3d -lctru -lm
SRC     := $(wildcard source/*.c source/core/*.c)
OBJ     := $(SRC:source/%.c=$(B)/%.o) $(B)/obrazy.t3x.o $(B)/gabarito.bcfnt.o
MAKEROM ?= makerom
BANNER  ?= bannertool

.PHONY: all test clean
all: $(B)/zawias.3dsx $(if $(TEST),,$(B)/zawias.cia)

$(B)/%.o: source/%.c $(B)/obrazy.h $(wildcard source/*.h source/core/*.h) $(B)/obrazy.t3x.o $(B)/gabarito.bcfnt.o
	@mkdir -p $(@D)
	$(CC) $(CFLAGS) -c $< -o $@

$(B)/obrazy.t3x $(B)/obrazy.h &: gfx/gen/obrazy.t3s $(wildcard gfx/gen/*.png)
	@mkdir -p $(B)
	$(TOOLS)/tex3ds -i $< -H $(B)/obrazy.h -o $(B)/obrazy.t3x
$(B)/gabarito.bcfnt: gfx/gen/gabarito.ttf
	@mkdir -p $(B)
	$(TOOLS)/mkbcfnt -s 32 -o $@ $<
$(B)/%.o: $(B)/%
	cd $(B) && $(TOOLS)/bin2s -a 32 -H $(subst .,_,$*).h $* | $(CC) -x assembler - $(ARCH) -c -o $(@F)

$(B)/zawias.elf: $(OBJ)
	$(CC) -specs=3dsx.specs -g $(ARCH) -Wl,--gc-sections $^ $(LIBS) -o $@
$(B)/zawias.smdh: cia/icon.png
	$(BANNER) makesmdh -s "Zawias" -l "Zawias: gram zamiast scrollować" -p "Zawias" -i $< -o $@ -f visible,nosavebackups
$(B)/zawias.bnr: cia/banner.png cia/audio.wav
	$(BANNER) makebanner -i cia/banner.png -a cia/audio.wav -o $@
$(B)/zawias.3dsx: $(B)/zawias.elf $(B)/zawias.smdh
	$(TOOLS)/3dsxtool $< $@ --smdh=$(B)/zawias.smdh
$(B)/zawias.cia: $(B)/zawias.elf $(B)/zawias.smdh $(B)/zawias.bnr cia/zawias.rsf
	$(MAKEROM) -f cia -o $@ -elf $< -rsf cia/zawias.rsf -icon $(B)/zawias.smdh -banner $(B)/zawias.bnr -exefslogo -target t

test:
	@mkdir -p $(B)
	cc -std=gnu11 -Wall -Wextra -g -fsanitize=address,undefined source/core/*.c test/test_core.c -ljansson -lpthread -o $(B)/testy
	$(B)/testy
clean:
	rm -rf build build-test
