#ifndef __FUNCTION_H__
#define __FUNCTION_H__

#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include "main.h"

typedef struct 
{
    uint16_t light_val;
    uint16_t waterdeep_val;;
}function_adcval_t;
 

void Task_GetAdcVal(void * param);

#endif
