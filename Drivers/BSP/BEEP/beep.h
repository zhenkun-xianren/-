#ifndef __BEEP_H__
#define __BEEP_H__

#include "main.h"

#define BEEP_CLK_ENABLE()    RCC->APB2ENR |= RCC_APB2ENR_IOPAEN

#define BEEP_PORT GPIOA
#define BEEP_PIN  GPIO_PIN_0

extern uint16_t beep_flag;
extern uint16_t a_flag;

void beep_init(void);
void beep_on(void);
void beep_off(void);
void beeo_trg(void);
void Beep_Task(void*param);


#endif
