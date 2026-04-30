#ifndef __LED_H
#define __LED_H

#include "main.h"

#define LED_CLOCK_ENABKE() (RCC->APB2ENR |= RCC_APB2ENR_IOPCEN)
#define LED_PORT    GPIOC
#define LED_PIN     GPIO_PIN_13
#define LED_ON      (LED_PORT->BSRR = LED_PIN)      
#define LED_OFF     (LED_PORT->BSRR = (LED_PIN<<16))
#define LED_TOGGLE  (LED_PORT->ODR ^= LED_PIN)

void LED_Init(void);

#endif
