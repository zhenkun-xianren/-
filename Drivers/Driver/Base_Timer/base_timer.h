#ifndef __BASE_TIMER
#define __BASE_TIMER

#include "main.h"

uint8_t Check_Timer_Updata(TIM_TypeDef *TIM);
void btim_timx_int_init(TIM_TypeDef *TIM,uint16_t arr, uint16_t psc);


#endif
