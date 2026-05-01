#ifndef __NVIC_H
#define __NVIC_H

#include "main.h"

#define SR501_IRQn          EXTI9_5_IRQn
#define SR501_IRQHandler    EXTI9_5_IRQHandler
#define SR501_PORT            GPIOA
#define SR501_PIN           GPIO_PIN_8

void extix_init(void);

#endif

