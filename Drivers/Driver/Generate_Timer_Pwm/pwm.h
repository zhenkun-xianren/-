#ifndef __PWM_H
#define __PWM_H

#include "main.h"

void PWM_Init(void);
void TIM2_PWM_Init(uint32_t arr,uint32_t psc);

#endif
