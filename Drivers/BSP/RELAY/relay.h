#ifndef _RELAY_H
#define _RELAY_H

#include <stdint.h>
#include "main.h"

#define RELAY_COUNT 2

#define RELAY_ON  1
#define RELAY_OFF  0

enum {
    FAN_RELAY,
    DUMP_RELAY,
};

#define RELAYS_CLK_ENABLE()    RCC->APB2ENR |= RCC_APB2ENR_IOPAEN


#define FanRelay_PORT       GPIOA
#define FanRelay_PIN        GPIO_PIN_12
#define DumpRelay_PORT       GPIOB
#define DumpRelay_PIN        GPIO_PIN_15



typedef struct {
    GPIO_TypeDef *port;
    uint32_t pin;
    uint8_t state;          // 0: OFF, 1: ON
} Relay;


extern Relay relays[RELAY_COUNT];

void relay_init(void);
void relay_set(uint8_t relay, uint8_t state);
void relay_toggle(uint8_t relay);
uint8_t relay_get(uint8_t relay);

#endif /* _RELAY_H */
